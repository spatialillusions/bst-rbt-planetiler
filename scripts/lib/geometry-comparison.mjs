// Diagnostic matching only: nearby features are not evidence of identical source identity.
export const attributeSignature = (properties,propertyTypes={}) => JSON.stringify(Object.fromEntries(Object.entries(properties).sort(([a],[b]) => a.localeCompare(b)).map(([key,value])=>{
  // The MVT decoder retains unsafe int64 values as decimal strings. Compare
  // their exact numeric value with integer-valued floats without conflating
  // actual string attributes or rounding int64 values through a JS Number.
  if(typeof value==='string' && ['int','uint','sint'].includes(propertyTypes[key]))value={$numericInteger:BigInt(value).toString()};
  else if(typeof value==='number' && Number.isInteger(value) && !Number.isSafeInteger(value))value={$numericInteger:BigInt(value).toString()};
  return [key,value];
})));
const pointKey = p => `${p[0]},${p[1]}`;
const same = (a,b) => a[0] === b[0] && a[1] === b[1];
function canonicalPath(path, closed) {
  const points = path.filter((p,i) => !i || !same(p,path[i-1]));
  if (closed && points.length > 1 && same(points[0],points.at(-1))) points.pop();
  if (!points.length) return '';
  if (!closed) return [points.map(pointKey).join(';'),points.toReversed().map(pointKey).join(';')].sort()[0];
  const smallest = points.map(pointKey).sort()[0], choices = [];
  for (let i=0;i<points.length;i++) if (pointKey(points[i]) === smallest) {
    for (const direction of [1,-1]) choices.push(points.map((_,j) => pointKey(points[(i+direction*j+points.length)%points.length])).join(';'));
  }
  return choices.sort()[0];
}
export function geometrySignature(feature,extent) {
  return feature.type+':'+feature.geometry.map(p=>canonicalPath(p.map(([x,y])=>[x*4096/extent,y*4096/extent]),feature.type===3)).sort().join('|');
}
function prepared(feature, extent, index) {
  const paths = feature.geometry.map(p => p.map(([x,y]) => [x*4096/extent,y*4096/extent]));
  const vertices = paths.flat();
  const segments = paths.flatMap(p => p.slice(1).map((v,i) => [p[i],v]));
  const bounds = vertices.reduce((b,[x,y]) => [Math.min(b[0],x),Math.min(b[1],y),Math.max(b[2],x),Math.max(b[3],y)],[Infinity,Infinity,-Infinity,-Infinity]);
  const geometry = feature.type+':'+paths.map(p => canonicalPath(p,feature.type === 3)).sort().join('|');
  return { index, feature, paths, vertices, segments, bounds, geometry, attributes:attributeSignature(feature.properties,feature.propertyTypes) };
}
function pointSegmentSquared(p,a,b) {
  const dx=b[0]-a[0],dy=b[1]-a[1],denominator=dx*dx+dy*dy;
  const t=denominator ? Math.max(0,Math.min(1,((p[0]-a[0])*dx+(p[1]-a[1])*dy)/denominator)) : 0;
  return (p[0]-a[0]-t*dx)**2+(p[1]-a[1]-t*dy)**2;
}
function directedDistance(a,b) {
  let maximum=0;
  for (const point of a.vertices) {
    let minimum=Infinity;
    if (b.segments.length) for (const [start,end] of b.segments) minimum=Math.min(minimum,pointSegmentSquared(point,start,end));
    else for (const target of b.vertices) minimum=Math.min(minimum,(point[0]-target[0])**2+(point[1]-target[1])**2);
    maximum=Math.max(maximum,minimum);
  }
  return Math.sqrt(maximum);
}
export function vertexSegmentDistance(a,b) { return Math.max(directedDistance(a,b),directedDistance(b,a)); }
const stableAttributes = feature => attributeSignature(Object.fromEntries(Object.entries(feature.properties).filter(([key]) => !['area','length'].includes(key))),feature.propertyTypes);

export function compareGeometries(reference, candidate, { maximumDistance=32, maximumPairVertices=10000, exampleLimit=12 }={}) {
  const left=(reference?.features??[]).map((f,i) => prepared(f,reference.extent,i));
  const right=(candidate?.features??[]).map((f,i) => prepared(f,candidate.extent,i));
  const usedLeft=new Set(), usedRight=new Set(), pairs=[];
  const add=(a,b,method,distance=0) => { usedLeft.add(a.index);usedRight.add(b.index);pairs.push({a,b,method,distance}); };
  // Prefer equal attributes when identical geometries have multiple label/class rows.
  const geometries=new Map();
  for (const b of right) { const bucket=geometries.get(b.geometry)??[];bucket.push(b);geometries.set(b.geometry,bucket); }
  for (const a of left) {
    const available=(geometries.get(a.geometry)??[]).filter(b => !usedRight.has(b.index));
    const b=available.find(b => b.attributes === a.attributes)??available[0];
    if (b) add(a,b,'equivalent-path');
  }
  // Only mutual, uniquely nearest neighbours with the same stable attributes are paired.
  // Bounds pruning and explicit vertex budgets keep expensive diagnostics bounded.
  const edges=[], buckets=new Map(); let skippedLargePairs=0;
  for (const b of right) if (!usedRight.has(b.index)) {
    const key=b.feature.type+stableAttributes(b.feature), bucket=buckets.get(key)??[];
    bucket.push(b);buckets.set(key,bucket);
  }
  for (const a of left) if (!usedLeft.has(a.index)) for (const b of buckets.get(a.feature.type+stableAttributes(a.feature))??[]) {
    if (a.bounds.some((v,i) => Math.abs(v-b.bounds[i])>maximumDistance)) continue;
    if (a.vertices.length+b.vertices.length>maximumPairVertices) { skippedLargePairs++;continue; }
    const distance=vertexSegmentDistance(a,b);
    if (Number.isFinite(distance) && distance<=maximumDistance) edges.push({a,b,distance});
  }
  const best=(key) => {
    const result=new Map();
    for (const edge of edges) {
      const index=edge[key].index, previous=result.get(index);
      if (!previous || edge.distance<previous.distance) result.set(index,{...edge,ambiguous:false});
      else if (edge.distance === previous.distance) previous.ambiguous=true;
    }
    return result;
  };
  const bestLeft=best('a'),bestRight=best('b');
  for (const edge of bestLeft.values()) {
    const reverse=bestRight.get(edge.b.index);
    if (!edge.ambiguous && !reverse?.ambiguous && reverse?.a === edge.a) add(edge.a,edge.b,'mutual-nearest',edge.distance);
  }
  const distances=pairs.map(p=>p.distance).sort((a,b)=>a-b);
  const describe=p=>({
    referenceIndex:p.a.index,candidateIndex:p.b.index,method:p.method,distance:p.distance,
    referenceAttributes:p.a.feature.properties,candidateAttributes:p.b.feature.properties,
    referenceVertices:p.a.vertices.length,candidateVertices:p.b.vertices.length,
    referenceBounds:p.a.bounds,candidateBounds:p.b.bounds
  });
  const examples=pairs.filter(p=>p.distance>0 || p.a.attributes!==p.b.attributes).sort((a,b)=>b.distance-a.distance).slice(0,exampleLimit).map(describe);
  const equivalentPathAttributeDifferences={},equivalentPathAttributeExamples={},rankDifferences={named:0,unnamed:0};
  for(const pair of pairs.filter(p=>p.method==='equivalent-path')) {
    const a=pair.a.feature,b=pair.b.feature;
    for(const key of new Set([...Object.keys(a.properties),...Object.keys(b.properties)])) {
      if(attributeSignature({[key]:a.properties[key]},a.propertyTypes)!==attributeSignature({[key]:b.properties[key]},b.propertyTypes)) {
        equivalentPathAttributeDifferences[key]=(equivalentPathAttributeDifferences[key]??0)+1;
        const fieldExamples=equivalentPathAttributeExamples[key]??=[];
        if(fieldExamples.length<exampleLimit)fieldExamples.push(describe(pair));
        if(key==='rank')rankDifferences[a.properties.name || b.properties.name?'named':'unnamed']++;
      }
    }
  }
  return {
    units:'4096 units per tile edge', metric:'symmetric vertex-to-segment distance; not continuous Hausdorff or source identity', maximumDistance, maximumPairVertices,
    paired:pairs.length, equivalentPaths:pairs.filter(p=>p.method==='equivalent-path').length,
    sameAttributes:pairs.filter(p=>p.a.attributes===p.b.attributes).length,
    equivalentPathsWithDifferentAttributes:pairs.filter(p=>p.method==='equivalent-path' && p.a.attributes!==p.b.attributes).length,
    equivalentPathAttributeDifferences,equivalentPathAttributeExamples,rankDifferences,
    unmatchedReference:left.length-usedLeft.size,unmatchedCandidate:right.length-usedRight.size,skippedLargePairs,
    distance:{maximum:distances.at(-1)??null,median:distances.length?distances[Math.floor((distances.length-1)*0.5)]:null,p95:distances.length?distances[Math.floor((distances.length-1)*0.95)]:null}, examples
  };
}
