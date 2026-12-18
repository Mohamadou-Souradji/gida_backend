package com.gidajari.controller;

import com.gidajari.dto.AdminGestion.*;
import com.gidajari.dto.AdminVues.Page;
import com.gidajari.dto.Requetes.ProjetModificationRequest;
import com.gidajari.entity.Devis;
import com.gidajari.entity.Projet;
import com.gidajari.entity.enums.DevisStatus;
import com.gidajari.entity.enums.KycLevel;
import com.gidajari.entity.enums.ProfileType;
import com.gidajari.entity.enums.PropositionEtudeStatus;
import com.gidajari.security.CurrentUserProvider;
import com.gidajari.service.AdminGestionService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * Back-office "la main sur tout" : utilisateurs (qui ils sont, ce qu'ils font) et tout le contenu.
 * Lecture : tous les roles admin. Actions : super-admin (KYC pour la verification, finances pour
 * les chantiers et la lecture des conversations). Voir docs/API_ADMIN.md.
 */
@RestController
@RequestMapping("/api/admin")
@RequiredArgsConstructor
@PreAuthorize("hasRole('ADMIN')")
public class AdminGestionController {

    static final String SUPER = "hasRole('ADMIN_SUPER_ADMIN')";
    static final String KYC = "hasAnyRole('ADMIN_SUPER_ADMIN','ADMIN_OPERATEUR_KYC')";
    static final String FINANCES = "hasAnyRole('ADMIN_SUPER_ADMIN','ADMIN_GESTIONNAIRE_FINANCES')";

    private final AdminGestionService service;
    private final CurrentUserProvider currentUserProvider;

    // ---------------------------------------------------------------- utilisateurs

    @GetMapping("/utilisateurs")
    public Page<UtilisateurLigne> utilisateurs(@RequestParam(required = false) String q,
                                               @RequestParam(required = false) ProfileType profil,
                                               @RequestParam(required = false) KycLevel niveau,
                                               @RequestParam(required = false) Boolean actif,
                                               @RequestParam(defaultValue = "0") int page,
                                               @RequestParam(defaultValue = "20") int taille) {
        return service.utilisateurs(q, profil, niveau, actif, page, taille);
    }

    @GetMapping("/utilisateurs/{id}")
    public UtilisateurFiche fiche(@PathVariable String id) {
        return service.fiche(id);
    }

    @PreAuthorize(SUPER)
    @PatchMapping("/utilisateurs/{id}/statut")
    public UtilisateurLigne statut(@PathVariable String id, @Valid @RequestBody StatutCompteRequest req) {
        return service.changerStatut(id, req.actif(), req.motif(), currentUserProvider.getCurrentUser());
    }

    @PreAuthorize(SUPER)
    @PatchMapping("/utilisateurs/{id}/profil")
    public UtilisateurFiche profil(@PathVariable String id, @Valid @RequestBody ProfilRequest req) {
        return service.modifierProfil(id, req.champs(), currentUserProvider.getCurrentUser());
    }

    @PreAuthorize(KYC)
    @PatchMapping("/utilisateurs/{id}/verification")
    public UtilisateurLigne verification(@PathVariable String id, @Valid @RequestBody NiveauRequest req) {
        return service.changerNiveau(id, req.niveau(), req.motif(), currentUserProvider.getCurrentUser());
    }

    @PreAuthorize(SUPER)
    @PostMapping("/utilisateurs/{id}/mot-de-passe-temporaire")
    public MotDePasseTemporaire motDePasse(@PathVariable String id) {
        return service.reinitialiserMotDePasse(id, currentUserProvider.getCurrentUser());
    }

    @PostMapping("/utilisateurs/{id}/message")
    public ResponseEntity<Void> message(@PathVariable String id, @Valid @RequestBody MessageEquipeRequest req) {
        service.envoyerMessage(id, req.titre(), req.message(), currentUserProvider.getCurrentUser());
        return ResponseEntity.noContent().build();
    }

    // ---------------------------------------------------------------- historique des verifications

    /**
     * Historique des verifications : en attente, validees, refusees, decisions directes ; avec le
     * membre de l'equipe qui a decide. Filtres : statut, profil, traitePar (id du membre), q.
     */
    @GetMapping("/kyc/historique")
    public KycHistorique historiqueKyc(@RequestParam(required = false) String statut,
                                       @RequestParam(required = false) ProfileType profil,
                                       @RequestParam(required = false) String traitePar,
                                       @RequestParam(required = false) String q,
                                       @RequestParam(defaultValue = "0") int page,
                                       @RequestParam(defaultValue = "20") int taille) {
        return service.historiqueKyc(statut, profil, traitePar, q, page, taille);
    }

    // ---------------------------------------------------------------- projets

    @PreAuthorize(SUPER)
    @PutMapping("/projets/{id}")
    public Projet modifierProjet(@PathVariable String id, @Valid @RequestBody ProjetModificationRequest req) {
        return service.modifierProjet(id, req, currentUserProvider.getCurrentUser());
    }

    @PreAuthorize(SUPER)
    @PostMapping("/projets/{id}/retirer")
    public Projet retirerProjet(@PathVariable String id, @Valid @RequestBody MotifAdminRequest req) {
        return service.retirerProjet(id, req.motif(), currentUserProvider.getCurrentUser());
    }

    @PreAuthorize(SUPER)
    @PostMapping("/projets/{id}/remettre-en-ligne")
    public Projet remettreEnLigne(@PathVariable String id) {
        return service.remettreEnLigne(id, currentUserProvider.getCurrentUser());
    }

    // ---------------------------------------------------------------- devis et propositions

    @GetMapping("/devis")
    public Page<DevisResume> devis(@RequestParam(required = false) String q,
                                   @RequestParam(required = false) DevisStatus statut,
                                   @RequestParam(defaultValue = "0") int page,
                                   @RequestParam(defaultValue = "20") int taille) {
        return service.devis(q, statut, page, taille);
    }

    @GetMapping("/devis/{id}")
    public Devis devisDetail(@PathVariable String id) {
        return service.devisDetail(id);
    }

    @PreAuthorize(SUPER)
    @PostMapping("/devis/{id}/retirer")
    public DevisResume retirerDevis(@PathVariable String id, @Valid @RequestBody MotifAdminRequest req) {
        return service.retirerDevis(id, req.motif(), currentUserProvider.getCurrentUser());
    }

    @GetMapping("/propositions")
    public Page<PropositionResume> propositions(@RequestParam(required = false) String q,
                                                @RequestParam(required = false) PropositionEtudeStatus statut,
                                                @RequestParam(defaultValue = "0") int page,
                                                @RequestParam(defaultValue = "20") int taille) {
        return service.propositions(q, statut, page, taille);
    }

    @PreAuthorize(SUPER)
    @PostMapping("/propositions/{id}/retirer")
    public PropositionResume retirerProposition(@PathVariable String id, @Valid @RequestBody MotifAdminRequest req) {
        return service.retirerProposition(id, req.motif(), currentUserProvider.getCurrentUser());
    }

    // ---------------------------------------------------------------- chantiers

    @GetMapping("/chantiers")
    public Page<ChantierResume> chantiers(@RequestParam(required = false) String q,
                                          @RequestParam(defaultValue = "0") int page,
                                          @RequestParam(defaultValue = "20") int taille) {
        return service.chantiers(q, page, taille);
    }

    @PreAuthorize(FINANCES)
    @PostMapping("/chantiers/{id}/annuler")
    public ChantierResume annulerChantier(@PathVariable String id, @Valid @RequestBody MotifAdminRequest req) {
        return service.annulerChantier(id, req.motif(), currentUserProvider.getCurrentUser());
    }

    // ---------------------------------------------------------------- avis, produits, appels d'offres

    @GetMapping("/avis")
    public Page<AvisLigne> avis(@RequestParam(required = false) Boolean masques,
                                @RequestParam(defaultValue = "0") int page,
                                @RequestParam(defaultValue = "20") int taille) {
        return service.avis(masques, page, taille);
    }

    @PreAuthorize(SUPER)
    @PatchMapping("/avis/{id}/visibilite")
    public AvisLigne visibiliteAvis(@PathVariable String id, @Valid @RequestBody VisibiliteRequest req) {
        return service.changerVisibiliteAvis(id, req.visible(), req.motif(), currentUserProvider.getCurrentUser());
    }

    @GetMapping("/produits")
    public Page<ProduitLigne> produits(@RequestParam(required = false) String q,
                                       @RequestParam(required = false) Boolean visible,
                                       @RequestParam(defaultValue = "0") int page,
                                       @RequestParam(defaultValue = "20") int taille) {
        return service.produits(q, visible, page, taille);
    }

    @PreAuthorize(SUPER)
    @PatchMapping("/produits/{id}/visibilite")
    public ProduitLigne visibiliteProduit(@PathVariable String id, @Valid @RequestBody VisibiliteRequest req) {
        return service.changerVisibiliteProduit(id, req.visible(), req.motif(), currentUserProvider.getCurrentUser());
    }

    @GetMapping("/appels-offres")
    public Page<AppelOffreLigne> appelsOffres(@RequestParam(defaultValue = "0") int page,
                                              @RequestParam(defaultValue = "20") int taille) {
        return service.appelsOffres(page, taille);
    }

    @PreAuthorize(SUPER)
    @PostMapping("/appels-offres/{id}/cloturer")
    public AppelOffreLigne cloturer(@PathVariable String id, @Valid @RequestBody MotifAdminRequest req) {
        return service.cloturerAppelOffre(id, req.motif(), currentUserProvider.getCurrentUser());
    }

    // ---------------------------------------------------------------- conversations (mediation)

    /** Lecture journalisee d'une conversation : motif conseille (?motif=reclamation...). */
    @PreAuthorize(FINANCES)
    @GetMapping("/conversations/{id}/messages")
    public List<MessageLigne> messages(@PathVariable String id, @RequestParam(required = false) String motif) {
        return service.messages(id, motif, currentUserProvider.getCurrentUser());
    }
}
