// Component adapter only: parse the unchanged PBF with Imposm's vendored parser,
// attach complete raw member/node data, then call original projection/assembly.
// Compile inside the immutable Imposm checkout; never copy its algorithm here.
package main

import (
	"bytes"
	"context"
	"crypto/sha256"
	"encoding/hex"
	"encoding/json"
	"fmt"
	"os"
	"sort"
	"strconv"
	"time"

	osm "github.com/omniscale/go-osm"
	"github.com/omniscale/go-osm/parser/pbf"
	cachebinary "github.com/omniscale/imposm3/cache/binary"
	"github.com/omniscale/imposm3/geom"
	"github.com/omniscale/imposm3/geom/geos"
	"github.com/omniscale/imposm3/proj"
)

type graph struct {
	Nodes     map[int64]osm.Node
	Ways      map[int64]osm.Way
	Relations map[int64]osm.Relation
}
type member struct {
	ID       int64   `json:"id"`
	Role     string  `json:"role"`
	Type     int     `json:"type"`
	NodeRefs []int64 `json:"nodeRefs"`
}
type result struct {
	ID              int64    `json:"relationId"`
	Status          string   `json:"status"`
	Error           string   `json:"error,omitempty"`
	OriginalMembers []member `json:"originalMembers"`
	FinalRoles      []string `json:"finalRoles,omitempty"`
	Type            string   `json:"geometryType,omitempty"`
	Valid           bool     `json:"valid"`
	Empty           bool     `json:"empty"`
	Area            float64  `json:"areaCoordinateUnitsSquared"`
	Parts           int32    `json:"parts"`
	Coordinates     int32    `json:"coordinates"`
	EWKB            string   `json:"ewkbHex,omitempty"`
	WKBSha          string   `json:"ewkbBytesSha256,omitempty"`
	WKT             string   `json:"wkt,omitempty"`
}

func fail(err error) { fmt.Fprintln(os.Stderr, err); os.Exit(1) }

func load(raw []byte) (graph, error) {
	g := graph{map[int64]osm.Node{}, map[int64]osm.Way{}, map[int64]osm.Relation{}}
	nodes, ways, relations := make(chan []osm.Node), make(chan []osm.Way), make(chan []osm.Relation)
	parser := pbf.New(bytes.NewReader(raw), pbf.Config{Nodes: nodes, Ways: ways, Relations: relations, Concurrency: 1})
	ctx, cancel := context.WithTimeout(context.Background(), 30*time.Second)
	defer cancel()
	done := make(chan error, 1)
	go func() { done <- parser.Parse(ctx) }()
	for nodes != nil || ways != nil || relations != nil {
		select {
		case list, ok := <-nodes:
			if !ok {
				nodes = nil
				continue
			}
			for _, n := range list {
				if _, exists := g.Nodes[n.ID]; exists {
					return g, fmt.Errorf("duplicate node %d", n.ID)
				}
				g.Nodes[n.ID] = n
			}
		case list, ok := <-ways:
			if !ok {
				ways = nil
				continue
			}
			for _, w := range list {
				if _, exists := g.Ways[w.ID]; exists {
					return g, fmt.Errorf("duplicate way %d", w.ID)
				}
				g.Ways[w.ID] = w
			}
		case list, ok := <-relations:
			if !ok {
				relations = nil
				continue
			}
			for _, r := range list {
				if _, exists := g.Relations[r.ID]; exists {
					return g, fmt.Errorf("duplicate relation %d", r.ID)
				}
				g.Relations[r.ID] = r
			}
		case <-ctx.Done():
			return g, ctx.Err()
		}
		if len(g.Nodes) > 250000 || len(g.Ways) > 10000 || len(g.Relations) > 100 {
			return g, fmt.Errorf("component graph budget exceeded")
		}
	}
	return g, <-done
}

func assemble(raw osm.Relation, g graph, srid int, coordinateMode string) (result, error) {
	r := raw
	r.Members = append([]osm.Member(nil), raw.Members...)
	out := result{ID: r.ID, Status: "not-assembled", OriginalMembers: []member{}}
	for i, m := range r.Members {
		if m.Type != osm.WayMember {
			// The actual Imposm multipolygon assembler skips non-way members.
			out.OriginalMembers = append(out.OriginalMembers, member{m.ID, m.Role, int(m.Type), nil})
			continue
		}
		w, ok := g.Ways[m.ID]
		if !ok {
			return out, fmt.Errorf("missing way %d", m.ID)
		}
		w.Refs = append([]int64(nil), w.Refs...)
		w.Nodes = make([]osm.Node, len(w.Refs))
		for j, id := range w.Refs {
			n, ok := g.Nodes[id]
			if !ok {
				return out, fmt.Errorf("missing node %d", id)
			}
			if coordinateMode == "imposm-cache" {
				n.Long = cachebinary.IntToCoord(cachebinary.CoordToInt(n.Long))
				n.Lat = cachebinary.IntToCoord(cachebinary.CoordToInt(n.Lat))
			}
			w.Nodes[j] = n
		}
		out.OriginalMembers = append(out.OriginalMembers, member{m.ID, m.Role, int(m.Type), append([]int64(nil), w.Refs...)})
		// Match RelationWriter's projection and 0.1m ring-gap policy. Each duplicate
		// member occurrence receives its own way/nodes, as a cache lookup would.
		if srid == 3857 {
			proj.NodesToMerc(w.Nodes)
		}
		r.Members[i].Way = &w
		r.Members[i].Element = &w.Element
	}
	gap := .1
	if srid == 4326 {
		gap = 1e-6
	}
	prepared, err := geom.PrepareRelation(&r, srid, gap)
	if err != nil {
		out.Status = "prepare-rejected"
		out.Error = err.Error()
		return out, nil
	}
	built, err := prepared.Build()
	gctx := geos.NewGeos()
	defer gctx.Finish()
	if built.Geom != nil {
		defer gctx.Destroy(built.Geom)
	}
	if err != nil {
		out.Status = "build-rejected"
		out.Error = err.Error()
		return out, nil
	}
	if built.Geom == nil {
		return out, fmt.Errorf("assembler returned nil geometry without error")
	}
	rawWkb, err := hex.DecodeString(string(built.Wkb))
	if err != nil {
		return out, err
	}
	hash := sha256.Sum256(rawWkb)
	out.Status = "assembled"
	out.EWKB = string(built.Wkb)
	out.WKBSha = hex.EncodeToString(hash[:])
	out.WKT = gctx.AsWkt(built.Geom)
	out.Type = gctx.Type(built.Geom)
	out.Valid = gctx.IsValid(built.Geom)
	out.Empty = gctx.IsEmpty(built.Geom)
	out.Area = built.Geom.Area()
	out.Parts = gctx.NumGeoms(built.Geom)
	out.Coordinates = gctx.NumCoordinates(built.Geom)
	for _, m := range r.Members {
		out.FinalRoles = append(out.FinalRoles, m.Role)
	}
	return out, nil
}

func controls(srid int, coordinateMode string) ([]result, error) {
	g := graph{Nodes: map[int64]osm.Node{}, Ways: map[int64]osm.Way{}}
	for i, xy := range [][2]float64{{0, 0}, {.001, 0}, {.001, .001}, {0, .001}} {
		id := int64(i + 1)
		g.Nodes[id] = osm.Node{Element: osm.Element{ID: id}, Long: xy[0], Lat: xy[1]}
	}
	g.Ways[1] = osm.Way{Element: osm.Element{ID: 1}, Refs: []int64{1, 2, 3, 4, 1}}
	good := osm.Relation{Element: osm.Element{ID: 1}, Members: []osm.Member{{ID: 1, Type: osm.WayMember, Role: "outer"}}}
	a, err := assemble(good, g, srid, coordinateMode)
	if err != nil {
		return nil, err
	}
	low, high := 12000., 12500.
	if srid == 4326 {
		low, high = .9e-6, 1.1e-6
	}
	if a.Status != "assembled" || !a.Valid || a.Empty || a.Type != "Polygon" || a.Area < low || a.Area > high {
		return nil, fmt.Errorf("closed-square positive control failed")
	}
	g.Ways[1] = osm.Way{Element: osm.Element{ID: 1}, Refs: []int64{1, 2}}
	b, err := assemble(good, g, srid, coordinateMode)
	if err != nil {
		return nil, err
	}
	if b.Status != "prepare-rejected" {
		return nil, fmt.Errorf("open-line negative control failed")
	}
	return []result{a, b}, nil
}

func main() {
	if len(os.Args) != 6 {
		fail(fmt.Errorf("usage: relation-oracle RAW.pbf EXPECTED_SHA256 FRESH_REPORT.json SRID raw|imposm-cache"))
	}
	srid, err := strconv.Atoi(os.Args[4])
	if err != nil || (srid != 3857 && srid != 4326) {
		fail(fmt.Errorf("unsupported SRID"))
	}
	mode := os.Args[5]
	if mode != "raw" && mode != "imposm-cache" {
		fail(fmt.Errorf("unsupported coordinate mode"))
	}
	stat, err := os.Stat(os.Args[1])
	if err != nil {
		fail(err)
	}
	if stat.Size() < 1 || stat.Size() > 16*1024*1024 {
		fail(fmt.Errorf("input byte budget exceeded"))
	}
	raw, err := os.ReadFile(os.Args[1])
	if err != nil {
		fail(err)
	}
	hash := sha256.Sum256(raw)
	digest := hex.EncodeToString(hash[:])
	if digest != os.Args[2] {
		fail(fmt.Errorf("raw input SHA mismatch"))
	}
	g, err := load(raw)
	if err != nil {
		fail(err)
	}
	// Graph completeness is required for every way, including unused dependencies.
	for _, w := range g.Ways {
		for _, id := range w.Refs {
			if _, ok := g.Nodes[id]; !ok {
				fail(fmt.Errorf("missing way-node dependency %d", id))
			}
		}
	}
	for _, r := range g.Relations {
		for _, m := range r.Members {
			present := false
			switch m.Type {
			case osm.NodeMember:
				_, present = g.Nodes[m.ID]
			case osm.WayMember:
				_, present = g.Ways[m.ID]
			case osm.RelationMember:
				_, present = g.Relations[m.ID]
			}
			if !present {
				fail(fmt.Errorf("missing relation-member dependency %d/%d", m.Type, m.ID))
			}
		}
	}
	checks, err := controls(srid, mode)
	if err != nil {
		fail(err)
	}
	ids := make([]int64, 0, len(g.Relations))
	for id := range g.Relations {
		ids = append(ids, id)
	}
	sort.Slice(ids, func(i, j int) bool { return ids[i] < ids[j] })
	if len(ids) == 0 {
		fail(fmt.Errorf("input has no relations"))
	}
	results := []result{}
	for _, id := range ids {
		r, err := assemble(g.Relations[id], g, srid, mode)
		if err != nil {
			fail(err)
		}
		results = append(results, r)
	}
	gap := .1
	units := "metres-squared"
	if srid == 4326 {
		gap = 1e-6
		units = "degrees-squared"
	}
	report := map[string]any{"formatVersion": 1, "status": "component-executed", "executionPerformed": true, "parityAccepted": false,
		"scope": "original-imposm-relation-assembly", "fullAbtExecuted": false, "databaseImportExecuted": false, "inputSha256": digest, "inputBytes": len(raw),
		"nodeCount": len(g.Nodes), "wayCount": len(g.Ways), "relationCount": len(g.Relations), "completeReferences": true,
		"srid": srid, "maxRingGapCoordinateUnits": gap, "areaUnits": units, "coordinateMode": mode, "controls": checks, "relations": results, "rawGraph": g,
		"limitations": []string{"Direct original parser/coordinate codec/projection/PrepareRelation/Build component; mappings, physical cache lookup, database insertion, SQL and tile export are not executed.", "Output rejection is retained as an observation, not converted automatically into a source waiver."}}
	encoded, err := json.MarshalIndent(report, "", "  ")
	if err != nil {
		fail(err)
	}
	file, err := os.OpenFile(os.Args[3], os.O_WRONLY|os.O_CREATE|os.O_EXCL, 0600)
	if err != nil {
		fail(err)
	}
	if _, err = file.Write(append(encoded, '\n')); err != nil {
		file.Close()
		fail(err)
	}
	if err = file.Close(); err != nil {
		fail(err)
	}
	fmt.Printf("Component executed: %d nodes, %d ways, %d relations; report %s\n", len(g.Nodes), len(g.Ways), len(g.Relations), os.Args[3])
}
