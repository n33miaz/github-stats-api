package com.n33miaz.stats.controller;

import com.n33miaz.stats.service.SourceHealthTracker;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api")
@Tag(name = "Status", description = "Health of the upstream data sources")
public class StatusController {

    private final SourceHealthTracker sourceHealth;

    public StatusController(SourceHealthTracker sourceHealth) {
        this.sourceHealth = sourceHealth;
    }

    @Operation(summary = "Data source status", description = "ok, stale or failing per source, with the age in "
            + "seconds of the newest data and the time of the last failure. Does not call the upstream APIs.")
    @GetMapping("/status")
    public ResponseEntity<SourceHealthTracker.Report> getStatus() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(sourceHealth.report());
    }
}
