package com.example.depviz.service;

import com.example.depviz.model.DependencyGraph;
import com.example.depviz.model.DependencyGraph.Node;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

@Service
public class DependencyAnalyzerService {

    public enum Mode { ALL, LOCAL, GLOBAL }

    // Regex for package & import lines (Java/Kotlin)
    private static final Pattern PKG = Pattern.compile("^\\s*package\\s+([\\w\\.]+)\\s*;?");
    private static final Pattern IMPORT = Pattern.compile("^\\s*import\\s+(?:static\\s+)?([\\w\\.]+)\\s*;?");

    public DependencyGraph analyze(String inputPath, Mode mode) throws IOException {
        Path root = Paths.get(inputPath).toAbsolutePath().normalize();

        // Discover services per mode
        Map<String, List<Path>> serviceToSrcDirs;
        switch (mode) {
            case LOCAL -> serviceToSrcDirs = discoverSingleService(root);
            case GLOBAL -> serviceToSrcDirs = discoverMultipleServices(root);
            case ALL -> {
                // If root itself is a service, include it; also include any sub-services
                serviceToSrcDirs = discoverMultipleServices(root);
                if (serviceToSrcDirs.isEmpty()) {
                    // fallback: treat given path as a single service
                    serviceToSrcDirs = discoverSingleService(root);
                }
            }
            default -> throw new IllegalArgumentException("Unsupported mode: " + mode);
        }

        // Build a global map of FQCN -> (serviceName, filePath)
        Map<String, ServiceClass> fqcnIndex = new HashMap<>();
        for (var entry : serviceToSrcDirs.entrySet()) {
            String service = entry.getKey();
            for (Path srcDir : entry.getValue()) {
                try (Stream<Path> walk = Files.walk(srcDir)) {
                    walk.filter(Files::isRegularFile)
                            .filter(p -> endsWithAny(p.toString(), ".java", ".kt"))
                            .forEach(p -> {
                                SourceInfo info = extractSourceInfo(p);
                                if (info != null && info.className != null) {
                                    String fqcn = info.packageName == null || info.packageName.isEmpty()
                                            ? info.className
                                            : info.packageName + "." + info.className;
                                    fqcnIndex.putIfAbsent(fqcn, new ServiceClass(service, p, info.packageName, info.className));
                                }
                            });
                }
            }
        }

        // Build graph
        DependencyGraph graph = new DependencyGraph();

        // Add all nodes first
        for (var e : fqcnIndex.entrySet()) {
            String fqcn = e.getKey();
            ServiceClass sc = e.getValue();
            graph.addNode(new Node(sc.service, fqcn, sc.className));
        }

        // Add edges by scanning imports; also add heuristic intra-package references
        for (var e : fqcnIndex.entrySet()) {
            String fromFqcn = e.getKey();
            ServiceClass from = e.getValue();
            Node fromNode = new Node(from.service, fromFqcn, from.className);

            List<String> lines = Files.readAllLines(from.path);
            Set<String> alreadyLinked = new HashSet<>();

            for (String raw : lines) {
                String line = raw.trim();
                Matcher m = IMPORT.matcher(line);
                if (m.find()) {
                    String importedFq = m.group(1);

                    // If static import, trim member suffix: com.foo.Bar.MEMBER -> com.foo.Bar
                    int lastDot = importedFq.lastIndexOf('.');
                    if (line.startsWith("import static ") && lastDot > 0) {
                        importedFq = importedFq.substring(0, lastDot);
                    }

                    ServiceClass to = fqcnIndex.get(importedFq);
                    if (to != null) {
                        if (alreadyLinked.add(to.service + ":" + importedFq)) {
                            Node toNode = new Node(to.service, importedFq, to.className);
                            graph.addEdge(fromNode, toNode);
                        }
                    } else {
                        // Optional: include External node (commented out by default to reduce noise)
                        // String extId = "External:" + importedFq;
                        // Node extNode = new Node("External", importedFq, importedFq.substring(importedFq.lastIndexOf('.')+1));
                        // graph.addEdge(fromNode, extNode);
                    }
                }
            }

            // Heuristic for same-package references *without* import:
            // If class names in same package appear in the file text, create local edges.
            String pkgPrefix = from.packageName == null ? "" : from.packageName + ".";
            if (!pkgPrefix.isEmpty()) {
                String content = String.join("\n", lines);
                for (var other : fqcnIndex.entrySet()) {
                    String otherFq = other.getKey();
                    ServiceClass to = other.getValue();

                    if (!to.service.equals(from.service)) continue;            // only local heuristic
                    if (otherFq.equals(fromFqcn)) continue;                    // skip self
                    if (!otherFq.startsWith(pkgPrefix)) continue;              // same package subtree

                    // word boundary match on simple class name
                    if (wordAppears(content, to.className)) {
                        if (alreadyLinked.add(to.service + ":" + otherFq)) {
                            Node toNode = new Node(to.service, otherFq, to.className);
                            graph.addEdge(fromNode, toNode);
                        }
                    }
                }
            }
        }

        // If caller requested LOCAL or GLOBAL only, filter the view
        if (mode == Mode.LOCAL)  return graph.filterLocalOnly();
        if (mode == Mode.GLOBAL) return graph.filterGlobalOnly();
        return graph; // ALL (local+global)
    }

    // ---------- helpers ----------

    private static boolean endsWithAny(String s, String... suffixes) {
        for (String suf : suffixes) if (s.endsWith(suf)) return true;
        return false;
    }

    private static boolean wordAppears(String content, String simpleClass) {
        // \b doesn't catch '.' in some cases; this is fine for simple class names
        return Pattern.compile("\\b" + Pattern.quote(simpleClass) + "\\b").matcher(content).find();
    }

    private record SourceInfo(String packageName, String className) {}

    private SourceInfo extractSourceInfo(Path file) {
        String pkg = null;
        String cls = stripExt(file.getFileName().toString()); // primary = file name
        try {
            List<String> lines = Files.readAllLines(file);
            for (String line : lines) {
                Matcher m = PKG.matcher(line);
                if (m.find()) {
                    pkg = m.group(1);
                    break;
                }
            }
            return new SourceInfo(pkg, cls);
        } catch (IOException e) {
            return null;
        }
    }

    private static String stripExt(String name) {
        int i = name.lastIndexOf('.');
        return (i >= 0) ? name.substring(0, i) : name;
    }

    private Map<String, List<Path>> discoverSingleService(Path anyPath) throws IOException {
        // Determine service root and src dirs for one service
        Path serviceRoot = resolveServiceRoot(anyPath);
        String serviceName = serviceRoot.getFileName().toString();

        List<Path> srcDirs = new ArrayList<>();
        Path javaDir = serviceRoot.resolve("src/main/java");
        Path ktDir   = serviceRoot.resolve("src/main/kotlin");

        if (Files.isDirectory(javaDir)) srcDirs.add(javaDir);
        if (Files.isDirectory(ktDir))   srcDirs.add(ktDir);

        // If user passed directly to src or deeper, include it
        if (srcDirs.isEmpty()) {
            if (Files.isDirectory(anyPath)) srcDirs.add(anyPath);
        }

        Map<String, List<Path>> map = new LinkedHashMap<>();
        map.put(serviceName, srcDirs);
        return map;
    }

    private Map<String, List<Path>> discoverMultipleServices(Path root) throws IOException {
        Map<String, List<Path>> map = new LinkedHashMap<>();

        // Include root itself if it looks like a service
        Path javaDir = root.resolve("src/main/java");
        Path ktDir   = root.resolve("src/main/kotlin");
        if (Files.isDirectory(javaDir) || Files.isDirectory(ktDir)) {
            List<Path> srcs = new ArrayList<>();
            if (Files.isDirectory(javaDir)) srcs.add(javaDir);
            if (Files.isDirectory(ktDir))   srcs.add(ktDir);
            map.put(root.getFileName().toString(), srcs);
        }

        // Also scan immediate subdirectories for services
        try (DirectoryStream<Path> ds = Files.newDirectoryStream(root, Files::isDirectory)) {
            for (Path sub : ds) {
                Path j = sub.resolve("src/main/java");
                Path k = sub.resolve("src/main/kotlin");
                if (Files.isDirectory(j) || Files.isDirectory(k)) {
                    List<Path> srcs = new ArrayList<>();
                    if (Files.isDirectory(j)) srcs.add(j);
                    if (Files.isDirectory(k)) srcs.add(k);
                    map.put(sub.getFileName().toString(), srcs);
                }
            }
        }

        return map;
    }

    private Path resolveServiceRoot(Path p) {
        // If user gave .../src/main/java or .../src/main/kotlin -> go up to service root
        String norm = p.toString().replace('\\', '/');
        if (norm.endsWith("/src/main/java") || norm.endsWith("/src/main/kotlin")) {
            return p.getParent().getParent().getParent(); // .../service
        }
        if (norm.endsWith("/src") || norm.contains("/src/main/")) {
            // climb up until we reach the folder that contains "src"
            Path cur = p;
            while (cur != null && !cur.getFileName().toString().equals("src")) cur = cur.getParent();
            if (cur != null && cur.getParent() != null) return cur.getParent(); // service root
        }
        return p; // assume this is the service root already
    }

    private record ServiceClass(String service, Path path, String packageName, String className) {}
}
