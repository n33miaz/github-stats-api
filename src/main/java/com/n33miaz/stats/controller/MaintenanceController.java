package com.n33miaz.stats.controller;

import com.n33miaz.stats.filter.AdminSecretFilter;
import com.n33miaz.stats.service.CacheMaintenanceService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/admin")
@Tag(name = "Admin Maintenance", description = "Endpoints para gerenciamento manual de cache")
public class MaintenanceController {

    @Autowired
    private CacheMaintenanceService maintenanceService;

    @Operation(summary = "Forçar Atualização", description = "Dispara o processo de atualização de cache imediatamente (sem limpar o anterior).")
    @Parameter(name = AdminSecretFilter.SECRET_HEADER, in = ParameterIn.HEADER, required = true)
    @PostMapping("/refresh")
    public ResponseEntity<String> refreshCache() {
        new Thread(() -> maintenanceService.scheduledRefresh()).start();

        return ResponseEntity.ok("Processo de atualização iniciado em background. Verifique os logs.");
    }
}