# Small OSM regression fixtures

The PBF fixtures contain only two nature-reserve relations and their referenced ways/nodes from the supplied `planet-260921.osm.pbf`. They reproduce an extraction-completeness defect and an independently diagnosed invalid source relation. Data: © OpenStreetMap contributors, [ODbL 1.0](https://www.openstreetmap.org/copyright).

- `complete-reserve.osm.pbf`: relation 1463795 with all member ways; expected to produce valid park polygons. The original smart extract omitted some boundary ways.
- `reserves-with-invalid-source.osm.pbf`: the complete reserve plus relation 10626307. That relation has all members but overlapping ways 766510473 and 766510476; both Planetiler and osmium fail area assembly. The build must reject this fixture unless the exact input hash and diagnosed error have an explicit source exception. The production development exception for the Stockholm extract does not apply to this different fixture.

Generated using `osmium getid -r` from the completed regional extract, then `osmium merge`. Raw-tag GeoJSON fixtures are synthetic and exercise the small archive path separately. The PBF tests require no downloaded planet or auxiliary sources.
