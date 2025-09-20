package com.example.depviz.controller;

import com.example.depviz.model.DependencyGraph;
import com.example.depviz.service.DependencyAnalyzerService;
import com.example.depviz.service.DependencyAnalyzerService.Mode;
import org.springframework.web.bind.annotation.*;

import java.io.IOException;

@RestController
@RequestMapping("/dependencies")
public class DependencyController {

    private final DependencyAnalyzerService analyzer;

    public DependencyController(DependencyAnalyzerService analyzer) {
        this.analyzer = analyzer;
    }

    /**
     * Default endpoint: mode=ALL (local + global)
     * Example:
     *   /dependencies?path=C:/Disk%20D/POC/depviz                  (local if single service)
     *   /dependencies?path=C:/Disk%20D/POC                         (global if multiple services inside)
     *   /dependencies?path=C:/Disk%20D/POC&mode=local
     *   /dependencies?path=C:/Disk%20D/POC&mode=global
     */
    @GetMapping
    public DependencyGraph analyze(
            @RequestParam("path") String path,
            @RequestParam(value = "mode", required = false, defaultValue = "ALL") Mode mode
    ) throws IOException {
        return analyzer.analyze(path, mode);
    }

    // Convenience aliases:

    @GetMapping("/local")
    public DependencyGraph local(@RequestParam("path") String path) throws IOException {
        return analyzer.analyze(path, Mode.LOCAL);
    }

    @GetMapping("/global")
    public DependencyGraph global(@RequestParam("path") String path) throws IOException {
        return analyzer.analyze(path, Mode.GLOBAL);
    }
}
