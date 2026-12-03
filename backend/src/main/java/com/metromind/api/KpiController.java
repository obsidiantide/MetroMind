package com.metromind.api;

import com.metromind.kpi.KpiPipelineStatus;
import com.metromind.kpi.KpiRebuildJobs;
import com.metromind.kpi.KpiRecorder;
import com.metromind.kpi.MinuteKpi;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;
import java.util.List;
import java.util.Map;

@RestController
@Tag(name = "KPIs")
@RequestMapping("/api")
public class KpiController {

    private final KpiRecorder kpis;
    private final KpiRebuildJobs rebuilds;

    public KpiController(KpiRecorder kpis, KpiRebuildJobs rebuilds) {
        this.kpis = kpis;
        this.rebuilds = rebuilds;
    }

    /** Per-minute KPIs aggregated from the telemetry stream: the last {@code limit} closed minutes, oldest first. */
    @Operation(summary = "Last closed minutes of KPIs, oldest first")
    @GetMapping("/kpis")
    public List<MinuteKpi> kpis(@RequestParam(defaultValue = "60") @Min(1) @Max(1440) int limit) {
        return kpis.recent(limit);
    }

    /** Watermark per telemetry topic, minutes still open and samples dropped as late. */
    @Operation(summary = "Aggregation progress per telemetry topic")
    @GetMapping("/kpis/status")
    public KpiPipelineStatus status() {
        return kpis.status();
    }

    /**
     * Re-aggregates {@code [fromMinute, toMinute]} (minutes of simulated time, as in {@code MinuteKpi.minute}) from
     * the telemetry still retained on the Kafka topics and overwrites those minutes, e.g. after a fix to the
     * aggregation. Runs in the background: poll the returned {@code Location}.
     */
    @Operation(summary = "Rebuild a range of minutes from the retained telemetry topics (background job)")
    @PostMapping("/kpis/rebuild")
    public ResponseEntity<KpiRebuildJobs.Job> rebuild(@RequestParam long fromMinute, @RequestParam long toMinute) {
        KpiRebuildJobs.Job job = rebuilds.submit(fromMinute, toMinute);
        return ResponseEntity.accepted().location(URI.create("/api/kpis/rebuild/" + job.id())).body(job);
    }

    @Operation(summary = "Status, progress and, once done, the result of a KPI rebuild")
    @GetMapping("/kpis/rebuild/{id}")
    public ResponseEntity<KpiRebuildJobs.Job> rebuildJob(@PathVariable String id) {
        return ResponseEntity.of(rebuilds.get(id));
    }

    @Operation(summary = "KPI rebuilds still kept, newest first")
    @GetMapping("/kpis/rebuild")
    public List<KpiRebuildJobs.Job> rebuildJobs() {
        return rebuilds.recent();
    }

    @ExceptionHandler(KpiRebuildJobs.ConflictException.class)
    public ResponseEntity<Map<String, String>> conflict(KpiRebuildJobs.ConflictException e) {
        return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("error", e.getMessage()));
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<Map<String, String>> badRequest(IllegalArgumentException e) {
        return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
    }
}
