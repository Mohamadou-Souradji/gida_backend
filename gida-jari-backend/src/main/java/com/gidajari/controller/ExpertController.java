package com.gidajari.controller;

import com.gidajari.dto.Requetes.PropositionRequest;
import com.gidajari.entity.IngenieurArchitecte;
import com.gidajari.entity.PhaseEtude;
import com.gidajari.entity.Projet;
import com.gidajari.entity.PropositionEtude;
import com.gidajari.entity.enums.KycLevel;
import com.gidajari.entity.enums.PropositionEtudeStatus;
import com.gidajari.repository.IngenieurArchitecteRepository;
import com.gidajari.repository.ProjetRepository;
import com.gidajari.repository.PropositionEtudeRepository;
import com.gidajari.security.CurrentUserProvider;
import com.gidajari.service.KYCService;
import com.gidajari.service.NotificationService;
import com.gidajari.service.PropositionService;
import com.gidajari.service.exception.RessourceIntrouvableException;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;
import java.util.List;

/**
 * Profil 4bis (CDC) - Ingenieur / Architecte.
 * Roadmap 50% :
 *  - Creation de profil expert (numero d'ordre, diplome, agrement ministeriel)
 *  - Configuration de la grille tarifaire (horaire et forfaitaire)
 *  - Module de creation et d'envoi de propositions d'etudes decoupees en phases
 */
@RestController
@RequestMapping("/api/experts")
@RequiredArgsConstructor
@PreAuthorize("hasRole('INGENIEUR_ARCHITECTE')")
public class ExpertController {

    private final IngenieurArchitecteRepository expertRepository;
    private final ProjetRepository projetRepository;
    private final PropositionEtudeRepository propositionRepository;
    private final CurrentUserProvider currentUserProvider;
    private final KYCService kycService;
    private final NotificationService notificationService;
    private final PropositionService propositionService;

    @GetMapping("/{id}")
    @PreAuthorize("isAuthenticated()")
    public IngenieurArchitecte getProfil(@PathVariable String id) {
        return expertRepository.findById(id).orElseThrow(() -> new RessourceIntrouvableException("Expert introuvable"));
    }

    /**
     * Compléter le profil expert avec les informations spécifiques.
     * L'utilisateur doit être connecté.
     */
    @PatchMapping("/complete-profile")
    @Transactional
    public IngenieurArchitecte completerProfil(@RequestBody IngenieurArchitecte dto) {
        String userId = currentUserProvider.getCurrentUserId();
        IngenieurArchitecte existant = expertRepository.findById(userId)
                .orElseThrow(() -> new RessourceIntrouvableException("Expert introuvable"));
        
        // Mettre à jour les champs spécifiques
        if (dto.getSpecialite() != null) {
            existant.setSpecialite(dto.getSpecialite());
        }
        if (dto.getNumeroOrdre() != null) {
            existant.setNumeroOrdre(dto.getNumeroOrdre());
        }
        if (dto.getAgrementMinisteriel() != null) {
            existant.setAgrementMinisteriel(dto.getAgrementMinisteriel());
        }
        
        IngenieurArchitecte saved = expertRepository.save(existant);
        kycService.verifierIdentiteDeclaree(saved);
        return saved;
    }

    /** Configure la grille tarifaire de l'expert CONNECTE (id resolu depuis le JWT). */
    @PatchMapping("/grille-tarifaire")
    public IngenieurArchitecte configurerGrilleTarifaire(@RequestBody String grilleTarifaireJson) {
        IngenieurArchitecte existant = getProfil(currentUserProvider.getCurrentUserId());
        existant.setGrilleTarifaireJson(grilleTarifaireJson);
        return expertRepository.save(existant);
    }

    /**
     * Cree une proposition d'etudes (brouillon) decoupee en phases : montant et duree par phase,
     * delai global. cleEnvoi : un double appui ne cree qu'une proposition (RG-20).
     */
    @PostMapping("/propositions")
    public PropositionEtude creerProposition(@Valid @RequestBody PropositionRequest req) {
        return propositionService.creer(currentUserProvider.getCurrentUserId(), req);
    }

    /** Envoie la proposition au client (idempotent : un second appui ne renvoie rien de plus). */
    @PostMapping("/propositions/{id}/envoyer")
    public PropositionEtude envoyerProposition(@PathVariable String id) {
        return propositionService.envoyer(id, currentUserProvider.getCurrentUser());
    }

    @PostMapping("/propositions/{id}/retirer")
    public PropositionEtude retirerProposition(@PathVariable String id) {
        return propositionService.retirer(id, currentUserProvider.getCurrentUser());
    }

    /** Mes propositions d'etudes (expert CONNECTE). */
    @GetMapping("/propositions/mes-propositions")
    public List<PropositionEtude> mesPropositions() {
        return propositionRepository.findByExpertIdOrderByCreatedAtDesc(currentUserProvider.getCurrentUserId());
    }
}
