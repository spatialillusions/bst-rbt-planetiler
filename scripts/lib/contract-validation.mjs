export function validateLayers(layers, contract, zoom) {
  const errors = [];
  const expectedExtent = contract.precision.observedReferenceExtent[String(zoom)];
  for (const layer of layers) {
    if (contract.excludedLayers.includes(layer.name)) continue;
    const definition = contract.layers.find(l => l.id === layer.name);
    if (!definition) { errors.push(`${layer.name}: unexpected layer`); continue; }
    if (layer.extent !== expectedExtent) errors.push(`${layer.name}: extent ${layer.extent}, expected ${expectedExtent}`);
    if (zoom < definition.minzoom || zoom > definition.maxzoom) errors.push(`${layer.name}: outside configured zoom envelope`);
    const geometryType = { point: 1, linestring: 2, polygon: 3 }[definition.geometry];
    const fields = Object.fromEntries(definition.attributes.map(a => [a.name, a.type]));
    for (const [index, feature] of layer.features.entries()) {
      if (feature.type !== geometryType) errors.push(`${layer.name}/${index}: geometry type ${feature.type}, expected ${geometryType}`);
      for (const [key, type] of Object.entries(feature.propertyTypes)) {
        const expected = fields[key];
        const valid = expected === 'string' ? type === 'string' : ['bool', 'boolean'].includes(expected) ? type === 'bool'
          : ['int', 'integer'].includes(expected) ? ['int', 'uint', 'sint'].includes(type)
          : ['float', 'double'].includes(expected) ? ['float', 'double', 'int', 'uint', 'sint'].includes(type) : false;
        if (!valid) errors.push(`${layer.name}/${index}/${key}: ${type}, expected ${expected ?? 'no such field'}`);
      }
    }
  }
  return errors;
}
