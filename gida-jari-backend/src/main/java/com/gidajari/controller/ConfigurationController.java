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

    /** A12 : types de document acceptes pour chaque niveau de verification. */
    @GetMapping("/api/public/types-documents")
    public java.util.Map<String, java.util.List<String>> typesDocuments() {
        java.util.Map<String, java.util.List<String>> m = new java.util.LinkedHashMap<>();
        com.gidajari.service.KYCService.TYPES.entrySet().stream()
                .sorted(java.util.Map.Entry.comparingByKey())
                .forEach(e -> m.put(e.getKey().name(), e.getValue()));
        return m;
    }

    /** Listes de valeurs (annexe C3 et C3 bis) : ordre alphabetique, "Autre" en dernier (AN-04, R-17). */
    @GetMapping("/api/public/listes")
    public com.gidajari.service.ListesReference.Listes listes() {
        return com.gidajari.service.ListesReference.toutes();
    }
}
