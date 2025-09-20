package com.example.depviz.model;

import java.util.*;

public class DependencyGraph {

    // --- Public DTOs for easy JSON ---
    public static class Node {
        private final String id;            // e.g. "orders:com.acme.orders.api.OrderController"
        private final String className;     // e.g. "OrderController"
        private final String qualifiedName; // e.g. "com.acme.orders.api.OrderController"
        private final String serviceName;   // e.g. "orders"

        public Node(String serviceName, String qualifiedName, String className) {
            this.id = serviceName + ":" + qualifiedName;
            this.serviceName = serviceName;
            this.qualifiedName = qualifiedName;
            this.className = className;
        }

        public String getId() { return id; }
        public String getClassName() { return className; }
        public String getQualifiedName() { return qualifiedName; }
        public String getServiceName() { return serviceName; }
    }

    public static class Edge {
        private final String from;       // Node.id
        private final String to;         // Node.id
        private final boolean crossService;

        public Edge(String from, String to, boolean crossService) {
            this.from = from;
            this.to = to;
            this.crossService = crossService;
        }

        public String getFrom() { return from; }
        public String getTo() { return to; }
        public boolean isCrossService() { return crossService; }
    }

    // --- Internal storage ---
    private final Map<String, Node> nodesById = new LinkedHashMap<>();
    private final List<Edge> edges = new ArrayList<>();

    // --- API ---
    public void addNode(Node node) {
        nodesById.putIfAbsent(node.getId(), node);
    }

    public void addEdge(Node from, Node to) {
        // Ensure nodes exist
        addNode(from);
        addNode(to);
        edges.add(new Edge(from.getId(), to.getId(),
                !from.getServiceName().equals(to.getServiceName())));
    }

    // --- For JSON ---
    public List<Node> getNodes() { return new ArrayList<>(nodesById.values()); }
    public List<Edge> getEdges() { return edges; }

    // --- Utilities for filtering views ---
    public DependencyGraph filterLocalOnly() {
        DependencyGraph g = new DependencyGraph();
        for (Node n : nodesById.values()) g.addNode(n);
        for (Edge e : edges) {
            if (!e.isCrossService()) {
                Node from = nodesById.get(e.getFrom());
                Node to   = nodesById.get(e.getTo());
                g.addEdge(from, to);
            }
        }
        return g;
    }

    public DependencyGraph filterGlobalOnly() {
        DependencyGraph g = new DependencyGraph();
        for (Node n : nodesById.values()) g.addNode(n);
        for (Edge e : edges) {
            if (e.isCrossService()) {
                Node from = nodesById.get(e.getFrom());
                Node to   = nodesById.get(e.getTo());
                g.addEdge(from, to);
            }
        }
        return g;
    }
}
