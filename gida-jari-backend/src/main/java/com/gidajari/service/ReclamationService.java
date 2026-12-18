package com.gidajari.service;

import com.gidajari.dto.Fiches;
import com.gidajari.entity.*;
import com.gidajari.entity.enums.DecisionReclamation;
import com.gidajari.entity.enums.JalonStatus;
import com.gidajari.entity.enums.ReclamationStatus;
import com.gidajari.repository.EscrowTransactionRepository;
import com.gidajari.repository.JalonRepository;
import com.gidajari.repository.ReclamationRepository;
import com.gidajari.repository.UserRepository;
import com.gidajari.service.exception.AccesRefuseException;
import com.gidajari.service.exception.RessourceIntrouvableException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Reclamations sur une etape (RG-28 a RG-30, D-06, correction de AN-07). Une reclamation suspend
 * SEULEMENT le versement de l'etape concernee : les autres etapes continuent, la messagerie reste
 * ouverte. L'auteur peut la retirer tant qu'elle n'est pas resolue ; Gida Jari la clot par une
 * decision ecrite visible des deux parties : verser, rembourser, partager ou reprendre.
 */
@Service
public class ReclamationService {

    public static final Set<ReclamationStatus> EN_COURS = EnumSet.of(ReclamationStatus.OUVERTE, ReclamationStatus.EN_MEDIATION);

    private final ReclamationRepository reclamationRepository;
    private final EscrowTransactionRepository escrowTransactionRepository;
    private final JalonRepository jalonRepository;
    private final UserRepository userRepository;
    private final EscrowService escrowService;
    private final NotificationService notificationService;
    private final AdminJournalService journal;
    private final int delaiMediationHeures;

    public ReclamationService(ReclamationRepository reclamationRepository,
                              EscrowTransactionRepository escrowTransactionRepository,
                              JalonRepository jalonRepository, UserRepository userRepository,
                              EscrowService escrowService, NotificationService notificationService,
                              AdminJournalService journal,
                              @Value("${gida-jari.reclamation.delai-mediation-heures:72}") int delaiMediationHeures) {
        this.reclamationRepository = reclamationRepository;
        this.escrowTransactionRepository = escrowTransactionRepository;
        this.jalonRepository = jalonRepository;
        this.userRepository = userRepository;
        this.escrowService = escrowService;
        this.notificationService = notificationService;
        this.journal = journal;
        this.delaiMediationHeures = delaiMediationHeures;
    }

    public int getDelaiMediationHeures() {
        return delaiMediationHeures;
    }

    /** Ce que voit chaque partie (RG-29) : la reclamation et l'encadre explicatif. */
    public record ReclamationVue(Reclamation reclamation, String chantierTitre, String auteurNom,
                                 boolean jeSuisLAuteur, boolean peutRetirer, Map<String, String> encadre) {}

    // ------------------------------------------------------------------ Parties du chantier

    /** Ouvre une reclamation sur une etape (apres le "Etes-vous sur ?" de l'ecran, RG-28). */
    @Transactional
    public ReclamationVue ouvrir(String chantierId, User auteur, String etapeId, String motif, List<String> photos) {
        EscrowTransaction t = escrowService.getOrThrow(chantierId);
        boolean estClient = t.getPayeur().getId().equals(auteur.getId());
        boolean estPrestataire = t.getBeneficiaire().getId().equals(auteur.getId());
        if (!estClient && !estPrestataire) {
            throw new AccesRefuseException("Seules les parties du chantier peuvent ouvrir une réclamation");
        }
        Jalon jalon = jalonRepository.findById(etapeId)
                .orElseThrow(() -> new RessourceIntrouvableException("Étape introuvable"));
        EscrowMilestone tranche = escrowService.trancheDuJalon(t, jalon);
        if (!tranche.isDepose()) {
            throw new IllegalStateException("Aucun argent n'est déposé pour cette étape : écrivez plutôt dans la messagerie");
        }
        if (tranche.isLibere() || jalon.getStatut() == JalonStatus.ANNULE) {
            throw new IllegalStateException("Cette étape est déjà réglée");
        }
        if (!reclamationRepository.findByJalonIdAndStatutIn(jalon.getId(), EN_COURS).isEmpty()
                || jalon.getStatut() == JalonStatus.LITIGE) {
            throw new IllegalStateException("Une réclamation est déjà en cours sur cette étape");
        }
        Reclamation r = new Reclamation();
        r.setEscrowTransaction(t);
        r.setJalon(jalon);
        r.setAuteur(auteur);
        r.setMotif(motif.trim());
        if (photos != null && !photos.isEmpty()) {
            r.setPhotos(String.join(",", photos.stream().map(String::trim).filter(x -> !x.isEmpty()).toList()));
        }
        r.setStatut(ReclamationStatus.OUVERTE);
        jalon.setStatutAvantReclamation(jalon.getStatut());
        jalon.setStatut(JalonStatus.LITIGE);
        jalonRepository.save(jalon);
        Reclamation saved = reclamationRepository.save(r);

        User autre = estClient ? t.getBeneficiaire() : t.getPayeur();
        // C7 "Reclamation ouverte"
        notificationService.notifier(autre, "Réclamation sur une étape",
                "Une réclamation est ouverte sur l'étape " + jalon.getOrdre() + " (" + jalon.getLibelle()
                        + "). Répondez sous 48 h ; l'équipe Gida Jari décide sous " + delaiMediationHeures + " heures.",
                "/reclamations/" + saved.getId());
        return vue(saved, auteur);
    }

    /** "Retirer la reclamation" : par son auteur, avant la decision (RG-30). */
    @Transactional
    public ReclamationVue retirer(String id, User auteur) {
        Reclamation r = getReclamation(id);
        if (!r.getAuteur().getId().equals(auteur.getId())) {
            throw new AccesRefuseException("Seul l'auteur peut retirer cette réclamation");
        }
        if (!EN_COURS.contains(r.getStatut())) {
            throw new IllegalStateException("Cette réclamation est déjà close");
        }
        r.setStatut(ReclamationStatus.RETIREE);
        r.setClosLe(Instant.now());
        reprendreEtape(r.getJalon());
        reclamationRepository.save(r);
        EscrowTransaction t = r.getEscrowTransaction();
        User autre = t.getPayeur().getId().equals(auteur.getId()) ? t.getBeneficiaire() : t.getPayeur();
        notificationService.notifier(autre, "Réclamation retirée",
                "La réclamation sur l'étape " + r.getJalon().getOrdre() + " a été retirée. Le chantier continue normalement.",
                "/chantiers/" + t.getId());
        return vue(r, auteur);
    }

    public List<ReclamationVue> duChantier(String chantierId, User lecteur) {
        EscrowTransaction t = escrowService.getOrThrow(chantierId);
        exigerPartie(t, lecteur);
        return reclamationRepository.findByEscrowTransactionIdOrderByCreatedAtDesc(chantierId).stream()
                .map(r -> vue(r, lecteur)).toList();
    }

    public ReclamationVue detail(String id, User lecteur, boolean admin) {
        Reclamation r = getReclamation(id);
        if (!admin) {
            exigerPartie(r.getEscrowTransaction(), lecteur);
        }
        return vue(r, lecteur);
    }

    // ------------------------------------------------------------------ Equipe Gida Jari

    public List<ReclamationVue> enCours(User admin) {
        return reclamationRepository.findByStatutInOrderByCreatedAtAsc(EN_COURS).stream().map(r -> vue(r, admin)).toList();
    }

    /** L'equipe prend la reclamation en charge : OUVERTE -> EN_MEDIATION. */
    @Transactional
    public ReclamationVue prendreEnCharge(String id, User admin) {
        Reclamation r = getReclamation(id);
        if (r.getStatut() != ReclamationStatus.OUVERTE) {
            throw new IllegalStateException("Cette réclamation n'est pas ouverte");
        }
        r.setStatut(ReclamationStatus.EN_MEDIATION);
        r.setPrisEnChargeLe(Instant.now());
        journal.journaliser(admin, "RECLAMATION_MEDIATION", "Reclamation", r.getId(), null);
        return vue(reclamationRepository.save(r), admin);
    }

    /**
     * Decision ecrite (RG-30) : VERSER l'etape au prestataire, REMBOURSER le client, PARTAGER
     * (montantPrestataireFcfa au prestataire, le reste au client) ou REPRENDRE (l'etape reprend
     * son cours). Visible des deux parties et notifiee (C7 "Reclamation close").
     */
    @Transactional
    public ReclamationVue decider(String id, User admin, DecisionReclamation decision, String texte, Long montantPrestataire) {
        Reclamation r = getReclamation(id);
        if (!EN_COURS.contains(r.getStatut())) {
            throw new IllegalStateException("Cette réclamation est déjà close");
        }
        EscrowTransaction t = r.getEscrowTransaction();
        Jalon jalon = r.getJalon();
        EscrowMilestone m = escrowService.trancheDuJalon(t, jalon);
        long montant = m.aVerserFcfa();
        switch (decision) {
            case VERSER -> {
                validerEtape(jalon);
                escrowService.crediterTranche(t, m);
            }
            case REMBOURSER -> {
                rembourser(t, m, montant);
                jalon.setStatut(JalonStatus.ANNULE);
                jalon.setStatutAvantReclamation(null);
                jalonRepository.save(jalon);
            }
            case PARTAGER -> {
                if (montantPrestataire == null || montantPrestataire <= 0 || montantPrestataire >= montant) {
                    throw new IllegalArgumentException("Pour un partage, indiquez la part du prestataire (entre 1 et "
                            + (montant - 1) + " FCFA)");
                }
                rembourser(t, m, montant - montantPrestataire);
                validerEtape(jalon);
                escrowService.crediterTranche(t, m);
                r.setMontantPrestataireFcfa(montantPrestataire);
            }
            case REPRENDRE -> reprendreEtape(jalon);
        }
        escrowService.mettreAJourAvancement(t);
        r.setStatut(ReclamationStatus.RESOLUE);
        r.setDecision(decision);
        r.setDecisionTexte(texte.trim());
        r.setDecidePar(admin);
        r.setClosLe(Instant.now());
        reclamationRepository.save(r);
        journal.journaliser(admin, "RECLAMATION_DECIDEE", "Reclamation", r.getId(), decision + " - " + texte);

        // C7 "Reclamation close" : les deux parties.
        String message = "La médiation sur l'étape " + jalon.getOrdre() + " (" + jalon.getLibelle()
                + ") est terminée. Consultez la décision : " + texte.trim();
        notificationService.notifier(t.getPayeur(), "Décision rendue", message, "/reclamations/" + r.getId());
        notificationService.notifier(t.getBeneficiaire(), "Décision rendue", message, "/reclamations/" + r.getId());
        return vue(r, admin);
    }

    // ------------------------------------------------------------------ Outils

    private void validerEtape(Jalon jalon) {
        jalon.setStatut(JalonStatus.VALIDE);
        jalon.setValideLe(Instant.now());
        jalon.setStatutAvantReclamation(null);
        jalonRepository.save(jalon);
    }

    private void reprendreEtape(Jalon jalon) {
        JalonStatus avant = jalon.getStatutAvantReclamation();
        jalon.setStatut(avant != null ? avant : JalonStatus.A_FAIRE);
        jalon.setStatutAvantReclamation(null);
        if (jalon.getStatut() == JalonStatus.SOUMIS) {
            // Le delai de validation repart de zero (pas d'auto-validation juste apres la mediation).
            jalon.setSoumisLe(Instant.now());
        }
        jalonRepository.save(jalon);
    }

    /** Rembourse le client. En mode demonstration (depot simule), aucun solde n'est credite. */
    private void rembourser(EscrowTransaction t, EscrowMilestone m, long montant) {
        if (montant <= 0) {
            return;
        }
        m.setRembourseFcfa((m.getRembourseFcfa() != null ? m.getRembourseFcfa() : 0L) + montant);
        t.setMontantRembourseFcfa((t.getMontantRembourseFcfa() != null ? t.getMontantRembourseFcfa() : 0L) + montant);
        if (!m.isDepotSimule()) {
            User client = t.getPayeur();
            client.setWalletBalance(client.getWalletBalance() + montant);
            userRepository.save(client);
        }
        escrowTransactionRepository.save(t);
    }

    private ReclamationVue vue(Reclamation r, User lecteur) {
        EscrowTransaction t = r.getEscrowTransaction();
        boolean auteur = lecteur != null && r.getAuteur().getId().equals(lecteur.getId());
        boolean enCours = EN_COURS.contains(r.getStatut());
        Map<String, String> encadre = new LinkedHashMap<>();
        int n = r.getJalon().getOrdre();
        if (enCours) {
            encadre.put("ceQuiSePasse", "Le versement de l'étape " + n + " est suspendu. Les autres étapes continuent "
                    + "et la messagerie reste ouverte.");
            encadre.put("ceQueVousPouvezFaire", auteur
                    ? "Ajoutez vos explications dans la messagerie. Vous pouvez retirer la réclamation si le problème est réglé."
                    : "Répondez dans la messagerie et envoyez vos photos ou explications. L'équipe Gida Jari vous contactera.");
            encadre.put("quiDecide", "L'équipe Gida Jari écoute les deux parties puis décide par écrit : verser, "
                    + "rembourser ou partager le montant de l'étape.");
            encadre.put("delai", "L'équipe vous contacte sous " + delaiMediationHeures + " heures.");
        } else if (r.getStatut() == ReclamationStatus.RESOLUE) {
            encadre.put("ceQuiSePasse", "Décision de Gida Jari : " + r.getDecisionTexte());
        } else {
            encadre.put("ceQuiSePasse", "La réclamation a été retirée. Le chantier continue normalement.");
        }
        return new ReclamationVue(r, t.getProjet().getTitre(), Fiches.nom(r.getAuteur()), auteur, auteur && enCours, encadre);
    }

    private static void exigerPartie(EscrowTransaction t, User u) {
        boolean partie = t.getPayeur().getId().equals(u.getId()) || t.getBeneficiaire().getId().equals(u.getId())
                || (t.getIngenieurSuivi() != null && t.getIngenieurSuivi().getId().equals(u.getId()));
        if (!partie) {
            throw new AccesRefuseException("Vous n'êtes pas partie à ce chantier");
        }
    }

    private Reclamation getReclamation(String id) {
        return reclamationRepository.findById(id)
                .orElseThrow(() -> new RessourceIntrouvableException("Réclamation introuvable"));
    }
}
