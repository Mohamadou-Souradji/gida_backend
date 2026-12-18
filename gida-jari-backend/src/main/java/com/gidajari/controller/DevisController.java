package com.gidajari.controller;

import com.gidajari.dto.Requetes.DevisRequest;
import com.gidajari.dto.Vues.DevisVue;
import com.gidajari.entity.Devis;
import com.gidajari.security.CurrentUserProvider;
import com.gidajari.service.AvanceService;
import com.gidajari.service.DevisService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * Devis en etapes (RG-14 a RG-18). Le prestataire (artisan, entreprise BTP) envoie, remplace,
 * retire, confirme ; le client compare, accepte, refuse. Voir docs/API_P1.md.
 */
@RestController
@RequestMapping("/api/devis")
@RequiredArgsConstructor
public class DevisController {

    private final DevisService devisService;
    private final AvanceService avanceService;
    private final CurrentUserProvider currentUserProvider;

    /** Plafond d'avance du prestataire connecte (DV-04, R-07) : le formulaire bloque au-dela. */
    @GetMapping("/mon-plafond-avance")
    @PreAuthorize("hasAnyRole('ARTISAN', 'ENTREPRISE_BTP')")
    public com.gidajari.dto.Vues.PlafondAvanceVue monPlafondAvance() {
        return avanceService.plafond(currentUserProvider.getCurrentUser());
    }

    // ----- Prestataire

    /** "Repondre par un devis" : remplace le devis actif precedent du meme prestataire (RG-15). */
    @PostMapping
    @PreAuthorize("hasAnyRole('ARTISAN', 'ENTREPRISE_BTP')")
    public Devis envoyer(@Valid @RequestBody DevisRequest req) {
        return devisService.envoyer(currentUserProvider.getCurrentUser(), req);
    }

    @GetMapping("/mes-devis")
    @PreAuthorize("hasAnyRole('ARTISAN', 'ENTREPRISE_BTP')")
    public List<Devis> mesDevis() {
        return devisService.mesDevis(currentUserProvider.getCurrentUser());
    }

    @PostMapping("/{id}/retirer")
    @PreAuthorize("hasAnyRole('ARTISAN', 'ENTREPRISE_BTP')")
    public Devis retirer(@PathVariable String id) {
        return devisService.retirer(id, currentUserProvider.getCurrentUser());
    }

    /** Accord du prestataire : cree le chantier avec les etapes du devis (RG-18). */
    @PostMapping("/{id}/confirmer")
    @PreAuthorize("hasAnyRole('ARTISAN', 'ENTREPRISE_BTP')")
    public Devis confirmer(@PathVariable String id) {
        return devisService.confirmer(id, currentUserProvider.getCurrentUser());
    }

    @PostMapping("/{id}/refuser-acceptation")
    @PreAuthorize("hasAnyRole('ARTISAN', 'ENTREPRISE_BTP')")
    public Devis refuserAcceptation(@PathVariable String id) {
        return devisService.refuserAcceptation(id, currentUserProvider.getCurrentUser());
    }

    // ----- Client

    /** "Devis recus" d'un projet, cote a cote (RG-16) : passe les devis ouverts a "Vu". */
    @GetMapping("/projet/{projetId}")
    @PreAuthorize("hasRole('CLIENT_PARTICULIER')")
    public List<DevisVue> devisDuProjet(@PathVariable String projetId) {
        return devisService.devisDuProjet(projetId, currentUserProvider.getCurrentUser());
    }

    /** Detail et recapitulatif avant "Accepter ce devis" (commission comprise, RG-17). */
    @GetMapping("/{id}")
    public DevisVue detail(@PathVariable String id) {
        return devisService.detail(id, currentUserProvider.getCurrentUser());
    }

    @PostMapping("/{id}/accepter")
    @PreAuthorize("hasRole('CLIENT_PARTICULIER')")
    public DevisVue accepter(@PathVariable String id) {
        return devisService.accepter(id, currentUserProvider.getCurrentUser());
    }

    @PostMapping("/{id}/annuler-acceptation")
    @PreAuthorize("hasRole('CLIENT_PARTICULIER')")
    public DevisVue annulerAcceptation(@PathVariable String id) {
        return devisService.annulerAcceptation(id, currentUserProvider.getCurrentUser());
    }

    @PostMapping("/{id}/refuser")
    @PreAuthorize("hasRole('CLIENT_PARTICULIER')")
    public DevisVue refuser(@PathVariable String id) {
        return devisService.refuser(id, currentUserProvider.getCurrentUser());
    }
}
