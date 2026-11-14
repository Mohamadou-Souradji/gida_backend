package com.gidajari.controller;

import com.gidajari.dto.Vues.ConfigurationVue;
import com.gidajari.service.DevisService;
import com.gidajari.service.ModeDemonstration;
import com.gidajari.service.ProjetService;
import com.gidajari.service.ReclamationService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Configuration publique lue par l'application au demarrage : mode demonstration et bandeau
 * (D-04, RG-23), paiement branche ou non ("Paiement bientot disponible"), delais affiches.
 */
@RestController
@RequiredArgsConstructor
public class ConfigurationController {

    private final ModeDemonstration modeDemonstration;
    private final DevisService devisService;
    private final ReclamationService reclamationService;

    @GetMapping("/api/public/configuration")
    public ConfigurationVue configuration() {
        return new ConfigurationVue(modeDemonstration.isActif(),
                modeDemonstration.isActif() ? ModeDemonstration.BANDEAU : null,
                modeDemonstration.isPaiementActif(), devisService.getValiditeJours(),
                devisService.getDelaiConfirmationHeures(), reclamationService.getDelaiMediationHeures(),
                ProjetService.PHOTOS_MAX);
    }
}
