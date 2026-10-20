package org.releasablebasemaptiles.rbt.geometry;

/** Dense source IDs permit a compact four-byte-per-record connectivity index. */
public final class IntComponents {
  private final int[] parent;
  public IntComponents(int maximumId) { parent = new int[Math.addExact(maximumId, 1)]; }
  public void add(int id) { parent[id] = -1; }
  public int root(int id) {
    int root = id;
    while (parent[root] > 0) root = parent[root];
    if (parent[root] == 0) throw new IllegalArgumentException("Unregistered component ID " + id);
    while (parent[id] > 0) { int next = parent[id]; parent[id] = root; id = next; }
    return root;
  }
  public int size(int id) { return -parent[root(id)]; }
  public void union(int a, int b) {
    int first = root(a), second = root(b);
    if (first == second) return;
    int lower = Math.min(first, second), upper = Math.max(first, second);
    parent[lower] += parent[upper]; parent[upper] = lower;
  }
  public long bytes() { return (long) parent.length * Integer.BYTES; }
}
