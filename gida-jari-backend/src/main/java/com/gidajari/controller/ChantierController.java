package com.gidajari.controller;

import com.gidajari.dto.Chantiers;
import com.gidajari.dto.Chantiers.ChantierVue;
import com.gidajari.dto.Fiches;
import com.gidajari.dto.Requetes.DepotRequest;
import com.gidajari.dto.Requetes.ReclamationRequest;
import com.gidajari.dto.Vues.ContactsVue;
import com.gidajari.entity.EscrowMilestone;
import com.gidajari.entity.EscrowTransaction;
import com.gidajari.entity.User;
import com.gidajari.repository.EscrowTransactionRepository;
import com.gidajari.security.CurrentUserProvider;
import com.gidajari.service.EscrowService;
import com.gidajari.service.MessagerieService;
import com.gidajari.service.ModeDemonstration;
import com.gidajari.service.ReclamationService;
import com.gidajari.service.ReclamationService.ReclamationVue;
import com.gidajari.service.exception.AccesRefuseException;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * "Mes chantiers" (RG-40) : seulement ceux dont la personne est partie (client, prestataire,
 * ingenieur rattache), filtre cote serveur. Detail en mots simples (B6), contacts apres
 * acceptation (RG-34), depot simule (RG-23), reclamations par etape (RG-28 a RG-30).
 */
@RestController
@RequiredArgsConstructor
public class ChantierController {

    private final EscrowTransactionRepository escrowTransactionRepository;
    private final EscrowService escrowService;
    private final MessagerieService messagerieService;
    private final ModeDemonstration modeDemonstration;
    private final ReclamationService reclamationService;
    private final com.gidajari.service.DocumentsService documentsService;
    private final CurrentUserProvider currentUserProvider;

    @GetMapping("/api/chantiers")
    @Transactional(readOnly = true)
    public List<ChantierVue> mesChantiers() {
        User moi = currentUserProvider.getCurrentUser();
        return escrowTransactionRepository.chantiersDe(moi.getId()).stream().map(t -> vue(t, moi)).toList();
    }

    @GetMapping("/api/chantiers/{id}")
    @Transactional(readOnly = true)
    public ChantierVue detail(@PathVariable String id) {
        User moi = currentUserProvider.getCurrentUser();
        EscrowTransaction t = escrowService.getOrThrow(id);
        role(t, moi);
        return vue(t, moi);
    }

    /** Numeros de telephone des parties : visibles une fois le chantier cree (devis accepte, RG-34). */
    @GetMapping("/api/chantiers/{id}/contacts")
    @Transactional(readOnly = true)
    public ContactsVue contacts(@PathVariable String id) {
        User moi = currentUserProvider.getCurrentUser();
        EscrowTransaction t = escrowService.getOrThrow(id);
        role(t, moi);
        User i = t.getIngenieurSuivi();
        return new ContactsVue(Fiches.Personne.de(t.getPayeur()), t.getPayeur().getPhone(),
                Fiches.Personne.de(t.getBeneficiaire()), t.getBeneficiaire().getPhone(),
                i != null ? Fiches.Personne.de(i) : null, i != null ? i.getPhone() : null);
    }

    /** "Simuler le depot" (mode demonstration, comptes de test) : etape suivante ou tout le chantier. */
    @PostMapping("/api/chantiers/{id}/simuler-depot")
    public ChantierVue simulerDepot(@PathVariable String id, @RequestBody(required = false) DepotRequest req) {
        User moi = currentUserProvider.getCurrentUser();
        EscrowTransaction t = escrowService.simulerDepot(id, moi, req != null && req.toutesLesEtapes());
        return vue(t, moi);
    }

    /** Reclamation sur une etape precise (RG-28) : l'ecran demande "Etes-vous sur ?" avant l'appel. */
    @PostMapping("/api/chantiers/{id}/reclamations")
    public ReclamationVue ouvrirReclamation(@PathVariable String id, @Valid @RequestBody ReclamationRequest req) {
        return reclamationService.ouvrir(id, currentUserProvider.getCurrentUser(), req.etapeId(), req.motif(), req.photos());
    }

    @GetMapping("/api/chantiers/{id}/reclamations")
    @Transactional(readOnly = true)
    public List<ReclamationVue> reclamations(@PathVariable String id) {
        return reclamationService.duChantier(id, currentUserProvider.getCurrentUser());
    }

    @GetMapping("/api/reclamations/{id}")
    @Transactional(readOnly = true)
    public ReclamationVue reclamation(@PathVariable String id) {
        return reclamationService.detail(id, currentUserProvider.getCurrentUser(), currentUserProvider.estAdmin());
    }

    /** "Retirer la reclamation" : par son auteur, tant qu'elle n'est pas resolue (RG-30). */
    @PostMapping("/api/reclamations/{id}/retirer")
    public ReclamationVue retirerReclamation(@PathVariable String id) {
        return reclamationService.retirer(id, currentUserProvider.getCurrentUser());
    }

    // ------------------------------------------------------------------

    private static String role(EscrowTransaction t, User u) {
        if (t.getPayeur().getId().equals(u.getId())) {
            return "CLIENT";
        }
        if (t.getBeneficiaire().getId().equals(u.getId())) {
            return "PRESTATAIRE";
        }
        if (t.getIngenieurSuivi() != null && t.getIngenieurSuivi().getId().equals(u.getId())) {
            return "INGENIEUR_SUIVI";
        }
        throw new AccesRefuseException("Vous n'êtes pas partie à ce chantier");
    }

    private ChantierVue vue(EscrowTransaction t, User moi) {
        String role = role(t, moi);
        long total = t.getMontantTotalFcfa() != null ? t.getMontantTotalFcfa() : 0L;
        long depose = t.montantDeposeFcfa();
        long verse = t.getMilestones().stream().filter(EscrowMilestone::isLibere)
                .mapToLong(m -> m.aVerserFcfa() - (m.getRembourseFcfa() != null ? m.getRembourseFcfa() : 0L)).sum();
        long rembourse = t.getMontantRembourseFcfa() != null ? t.getMontantRembourseFcfa() : 0L;
        long aDeposer = t.getMilestones().stream()
                .filter(m -> !m.isDepose() && m.getJalon() != null
                        && m.getJalon().getStatut() != com.gidajari.entity.enums.JalonStatus.ANNULE)
                .mapToLong(EscrowMilestone::aVerserFcfa).sum();
        var contrat = documentsService.contratDuChantier(t.getId()).orElse(null);
        boolean contratSigne = contrat == null || contrat.getStatut() == com.gidajari.entity.enums.ContratStatus.SIGNE;
        User autre = "CLIENT".equals(role) ? t.getBeneficiaire() : t.getPayeur();
        String conversationId = messagerieService.trouver(moi, autre, t.getProjet()).map(c -> c.getId()).orElse(null);
        var p = t.getProjet();
        return new ChantierVue(t.getId(), p.getId(), p.getTitre(), p.getLocalisation(),
                Fiches.Personne.de(t.getPayeur()), Fiches.Personne.de(t.getBeneficiaire()),
                t.getIngenieurSuivi() != null ? Fiches.Personne.de(t.getIngenieurSuivi()) : null,
                role, Chantiers.statut(t), t.getDelai(), total, depose, verse, rembourse, aDeposer,
                Chantiers.etapes(t), conversationId,
                modeDemonstration.isActif(), modeDemonstration.isActif() ? ModeDemonstration.BANDEAU : null,
                "CLIENT".equals(role) && aDeposer > 0 && contratSigne && modeDemonstration.simulationAutorisee(moi),
                modeDemonstration.isPaiementActif(),
                t.getDevis() != null ? t.getDevis().getId() : null, t.getCreatedAt(),
                contrat != null ? contrat.getId() : null, contrat != null ? contrat.getStatut().name() : null,
                t.avanceFcfa(), Chantiers.avancement(t), Chantiers.GARDE, t.getReceptionneLe());
    }
}
