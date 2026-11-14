package com.gidajari.controller;

import com.gidajari.dto.Requetes.DemandeDevisRequest;
import com.gidajari.dto.Requetes.DepotRequest;
import com.gidajari.dto.Requetes.ProjetModificationRequest;
import com.gidajari.entity.Conversation;
import com.gidajari.service.PropositionService;

import com.gidajari.dto.Requetes.EngagementRequest;
import com.gidajari.dto.Requetes.JalonRequest;
import com.gidajari.dto.Requetes.MotifRequest;
import com.gidajari.dto.Requetes.PaiementRequest;
import com.gidajari.dto.Requetes.ProjetRequest;
import com.gidajari.dto.Vues.ProjetVue;
import com.gidajari.entity.ClientParticulier;
import com.gidajari.entity.EscrowTransaction;
import com.gidajari.entity.Jalon;
import com.gidajari.entity.Projet;
import com.gidajari.entity.PropositionEtude;
import com.gidajari.entity.enums.PropositionEtudeStatus;
import com.gidajari.repository.ClientParticulierRepository;
import com.gidajari.repository.PropositionEtudeRepository;
import com.gidajari.security.CurrentUserProvider;
import com.gidajari.service.EscrowService;
import com.gidajari.service.KYCService;
import com.gidajari.service.NotificationService;
import com.gidajari.service.ProjetService;
import com.gidajari.service.exception.AccesRefuseException;
import com.gidajari.service.exception.RessourceIntrouvableException;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * Profil 1 - Client / Maitre d'ouvrage.
 * Roadmap 50% (Cahier des Charges, section 2) :
 *  - Auth OTP -> voir AuthController (commun aux 6 profils)
 *  - Gestion du profil client + soumission KYC de base -> voir KYCController
 *  - Creation, publication de projet et definition des jalons
 * Parcours complet du chantier : engagement d'un prestataire, paiement en
 * sequestre (Mobile Money), validation / rejet des jalons, propositions d'etudes.
 */
@RestController
@RequestMapping("/api/clients")
@RequiredArgsConstructor
@PreAuthorize("hasRole('CLIENT_PARTICULIER')")
public class ClientController {

    private final ClientParticulierRepository clientRepository;
    private final ProjetService projetService;
    private final EscrowService escrowService;
    private final CurrentUserProvider currentUserProvider;
    private final KYCService kycService;
    private final PropositionEtudeRepository propositionRepository;
    private final NotificationService notificationService;
    private final PropositionService propositionService;

    @GetMapping("/{id}")
    @PreAuthorize("isAuthenticated()")
    public ClientParticulier getProfil(@PathVariable String id) {
        return clientRepository.findById(id).orElseThrow(() -> new RessourceIntrouvableException("Client introuvable"));
    }

    /**
     * Compléter le profil client avec les informations spécifiques.
     * L'utilisateur doit être connecté.
     */
    @PatchMapping("/complete-profile")
    @Transactional
    public ClientParticulier completerProfil(@RequestBody ClientParticulier dto) {
        String userId = currentUserProvider.getCurrentUserId();
        ClientParticulier existant = clientRepository.findById(userId)
                .orElseThrow(() -> new RessourceIntrouvableException("Client introuvable"));
        
        // Mettre à jour uniquement les champs spécifiques (pas nom/prénom/adresse)
        if (dto.getTypeClient() != null) {
            existant.setTypeClient(dto.getTypeClient());
        }
        
        ClientParticulier saved = clientRepository.save(existant);
        kycService.verifierIdentiteDeclaree(saved);
        return saved;
    }

    // ----- Projets et jalons -----

    @GetMapping("/projets")
    public List<ProjetVue> mesProjets() {
        return projetService.mesProjets(currentUserProvider.getCurrentUserId());
    }

    /** Le client du projet est TOUJOURS l'utilisateur connecte (jamais une valeur du body). */
    @PostMapping("/projets")
    public Projet creerProjet(@Valid @RequestBody ProjetRequest req) {
        return projetService.creer(currentUserProvider.getCurrentUser(), req);
    }

    /** Publication : regle de gestion n4, niveau KYC minimum requis (NIVEAU_2). */
    @PostMapping("/projets/{projetId}/publier")
    public Projet publierProjet(@PathVariable String projetId) {
        return projetService.publier(projetId, currentUserProvider.getCurrentUser());
    }

    /** Bouton "Modifier" (RG-12) : tant qu'aucun devis n'est accepte. */
    @PutMapping("/projets/{projetId}")
    public Projet modifierProjet(@PathVariable String projetId, @Valid @RequestBody ProjetModificationRequest req) {
        return projetService.modifier(projetId, currentUserProvider.getCurrentUser(), req);
    }

    /** "Retirer le projet" (statut Retire), seulement avant tout chantier. */
    @PostMapping("/projets/{projetId}/retirer")
    public Projet retirerProjet(@PathVariable String projetId) {
        return projetService.retirer(projetId, currentUserProvider.getCurrentUser());
    }

    /**
     * "Demander un devis" a un professionnel sur un de ses projets (RG-45) : refuse s'il est
     * indisponible (RG-46). Renvoie la conversation ouverte avec lui pour ce projet.
     */
    @PostMapping("/projets/{projetId}/demander-devis")
    public Conversation demanderDevis(@PathVariable String projetId, @Valid @RequestBody DemandeDevisRequest req) {
        return projetService.demanderDevis(projetId, currentUserProvider.getCurrentUser(), req.prestataireId(), req.message());
    }

    /** Definition des jalons techniques (ancien parcours, facultatif : les etapes viennent du devis). */
    @PostMapping("/projets/{projetId}/jalons")
    public List<Jalon> definirJalons(@PathVariable String projetId, @Valid @RequestBody List<JalonRequest> jalons) {
        return projetService.ajouterJalons(projetId, currentUserProvider.getCurrentUser(), jalons);
    }

    @DeleteMapping("/jalons/{jalonId}")
    public ResponseEntity<Void> supprimerJalon(@PathVariable String jalonId) {
        projetService.supprimerJalon(jalonId, currentUserProvider.getCurrentUser());
        return ResponseEntity.noContent().build();
    }

    // ----- Sequestre (escrow) -----

    /**
     * Ancien "Engager" : supprime (D-01). Un chantier nait toujours d'un devis accepte par le client
     * puis confirme par le prestataire : POST /api/devis/{id}/accepter.
     */
    @PostMapping("/projets/{projetId}/engager")
    public EscrowTransaction engager(@PathVariable String projetId, @RequestBody(required = false) Object ignore) {
        throw new IllegalStateException("« Engager » n'existe plus : demandez un devis, puis acceptez-le "
                + "(le prestataire confirme ensuite).");
    }

    /**
     * Mode demonstration (RG-21, RG-23) : "Simuler le depot" de l'etape suivante, ou de tout le
     * chantier (toutesLesEtapes = true). Reserve aux comptes de test, sans argent reel.
     */
    @PostMapping("/escrow/{transactionId}/simuler-depot")
    public EscrowTransaction simulerDepot(@PathVariable String transactionId, @RequestBody(required = false) DepotRequest req) {
        return escrowService.simulerDepot(transactionId, currentUserProvider.getCurrentUser(), req != null && req.toutesLesEtapes());
    }

    /** Paiement Mobile Money vers le compte de sequestre (regle n1). */
    @PostMapping("/escrow/{transactionId}/payer")
    public EscrowTransaction payer(@PathVariable String transactionId, @Valid @RequestBody PaiementRequest req) {
        return escrowService.payer(transactionId, currentUserProvider.getCurrentUser(), req.operateur(), req.numero());
    }

    @PostMapping("/jalons/{jalonId}/valider")
    public Jalon validerJalon(@PathVariable String jalonId) {
        return escrowService.validerJalon(jalonId, currentUserProvider.getCurrentUser());
    }

    @PostMapping("/jalons/{jalonId}/rejeter")
    public Jalon rejeterJalon(@PathVariable String jalonId, @Valid @RequestBody MotifRequest req) {
        return escrowService.rejeterJalon(jalonId, currentUserProvider.getCurrentUser(), req.motif());
    }

    // ----- Propositions d'etudes recues (Ingenieurs / Architectes) -----

    @GetMapping("/propositions")
    public List<PropositionEtude> propositionsRecues() {
        return propositionService.recuesParLeClient(currentUserProvider.getCurrentUserId());
    }

    /** "Accepter" ou "Refuser" une proposition d'etudes, avec notification a l'ingenieur (RG-19). */
    @PatchMapping("/propositions/{id}/{decision}")
    public PropositionEtude deciderProposition(@PathVariable String id, @PathVariable String decision) {
        return propositionService.decider(id, currentUserProvider.getCurrentUser(), decision);
    }

    @PostMapping("/propositions/{id}/{decision}")
    public PropositionEtude deciderPropositionPost(@PathVariable String id, @PathVariable String decision) {
        return deciderProposition(id, decision);
    }
}
