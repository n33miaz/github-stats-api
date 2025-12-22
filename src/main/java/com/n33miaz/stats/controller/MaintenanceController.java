package com.n33miaz.stats.controller;

import com.n33miaz.stats.service.CacheMaintenanceService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/admin")
@Tag(name = "Admin Maintenance", description = "Endpoints para gerenciamento manual de cache")
public class MaintenanceController {

    @Autowired
    private CacheMaintenanceService maintenanceService;

    private static final String ADMIN_SECRET = "admin123";

    @Operation(summary = "Limpar Cache", description = "Força a limpeza imediata dos caches de estatísticas.")
    @PostMapping("/clear")
    public ResponseEntity<String> clearCache(@RequestParam String secret) {
        if (!ADMIN_SECRET.equals(secret)) {
            return ResponseEntity.status(403).body("Forbidden");
        }
        maintenanceService.evictDailyCaches();
        return ResponseEntity.ok("Caches de estatísticas limpos com sucesso.");
    }

    @Operation(summary = "Rodar Warm-up", description = "Força a atualização dos dados (GitHub/WakaTime) agora.")
    @PostMapping("/warm")
    public ResponseEntity<String> runWarmUp(@RequestParam String secret) {
        if (!ADMIN_SECRET.equals(secret)) {
            return ResponseEntity.status(403).body("Forbidden");
        }
        new Thread(() -> maintenanceService.warmUpCache()).start();
        return ResponseEntity.ok("Processo de aquecimento iniciado em background. Verifique os logs.");
    }
}