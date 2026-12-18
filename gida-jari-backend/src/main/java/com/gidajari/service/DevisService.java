package com.gidajari.service;

import com.gidajari.dto.Fiches;
import com.gidajari.dto.Requetes.DevisEtapeRequest;
import com.gidajari.dto.Requetes.DevisRequest;
import com.gidajari.dto.Vues.DevisVue;
import com.gidajari.entity.*;
import com.gidajari.entity.enums.DevisStatus;
import com.gidajari.entity.enums.KycLevel;
import com.gidajari.entity.enums.NiveauCommission;
import com.gidajari.entity.enums.ProfileType;
import com.gidajari.entity.enums.ProjetStatus;
import com.gidajari.repository.DevisRepository;
import com.gidajari.repository.NotationRepository;
import com.gidajari.repository.ProjetRepository;
import com.gidajari.service.exception.AccesRefuseException;
import com.gidajari.service.exception.RessourceIntrouvableException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

/**
 * Devis en etapes (RG-14 a RG-18, correction de AN-01, AN-02, AN-03).
 *
 * Parcours : le prestataire envoie un devis (ENVOYE) -> le client l'ouvre (VU) -> "Accepter ce
 * devis" (ACCEPTE_EN_ATTENTE, 48 h pour confirmer) -> le prestataire confirme (CONFIRME) : le
 * chantier est cree avec les etapes et les montants EXACTS du devis, la conversation du chantier
 * s'ouvre, les autres devis passent NON_RETENU. Aucun chantier sans l'accord du prestataire (D-01).
 */
@Slf4j
@Service
public class DevisService {

    /** Devis encore "vivants" : un seul par prestataire et par projet (RG-15). */
    public static final Set<DevisStatus> ACTIFS = EnumSet.of(DevisStatus.ENVOYE, DevisStatus.VU, DevisStatus.ACCEPTE_EN_ATTENTE);
    private static final Set<DevisStatus> EN_ATTENTE_DU_CLIENT = EnumSet.of(DevisStatus.ENVOYE, DevisStatus.VU);
    /** Ce que le client voit dans "Devis recus" (les remplaces et retires sont masques). */
    private static final Set<DevisStatus> VISIBLES_DU_CLIENT = EnumSet.of(DevisStatus.ENVOYE, DevisStatus.VU,
            DevisStatus.ACCEPTE_EN_ATTENTE, DevisStatus.CONFIRME, DevisStatus.NON_RETENU, DevisStatus.EXPIRE);

    private final DevisRepository devisRepository;
    private final ProjetRepository projetRepository;
    private final NotationRepository notationRepository;
    private final EscrowService escrowService;
    private final MessagerieService messagerieService;
    private final NotificationService notificationService;
    private final KYCService kycService;
    private final PropositionService propositionService;
    private final AvanceService avanceService;
    private final DocumentsService documentsService;
    private final int validiteJours;
    private final int delaiConfirmationHeures;

    public DevisService(DevisRepository devisRepository, ProjetRepository projetRepository,
                        NotationRepository notationRepository, EscrowService escrowService,
                        MessagerieService messagerieService, NotificationService notificationService,
                        KYCService kycService, PropositionService propositionService,
                        AvanceService avanceService, DocumentsService documentsService,
                        @Value("${gida-jari.devis.validite-jours:30}") int validiteJours,
                        @Value("${gida-jari.devis.delai-confirmation-heures:48}") int delaiConfirmationHeures) {
        this.devisRepository = devisRepository;
        this.projetRepository = projetRepository;
        this.notationRepository = notationRepository;
        this.escrowService = escrowService;
        this.messagerieService = messagerieService;
        this.notificationService = notificationService;
        this.kycService = kycService;
        this.propositionService = propositionService;
        this.avanceService = avanceService;
        this.documentsService = documentsService;
        this.validiteJours = validiteJours;
        this.delaiConfirmationHeures = delaiConfirmationHeures;
    }

    public int getValiditeJours() {
        return validiteJours;
    }

    public int getDelaiConfirmationHeures() {
        return delaiConfirmationHeures;
    }

    // ------------------------------------------------------------------ Cote prestataire

    /**
     * "Repondre par un devis" (RG-14). Si le prestataire a deja un devis actif non accepte sur ce
     * projet, le nouveau le remplace (version + 1, RG-15). Meme cleEnvoi = meme devis (RG-20).
     */
    @Transactional
    public Devis envoyer(User prestataire, DevisRequest req) {
        if (req.cleEnvoi() != null && !req.cleEnvoi().isBlank()) {
            var deja = devisRepository.findByCleEnvoi(req.cleEnvoi());
            if (deja.isPresent()) {
                if (!deja.get().getPrestataire().getId().equals(prestataire.getId())) {
                    throw new IllegalArgumentException("Clé d'envoi déjà utilisée");
                }
                return deja.get();
            }
        }
        if (prestataire.getProfileType() != ProfileType.ARTISAN && prestataire.getProfileType() != ProfileType.ENTREPRISE_BTP) {
            throw new AccesRefuseException("Seuls les artisans et les entreprises envoient des devis");
        }
        kycService.exigerNiveau(prestataire, KycLevel.NIVEAU_2_IDENTITE_DECLAREE);
        Projet projet = getProjet(req.projetId());
        if (projet.getClient().getId().equals(prestataire.getId())) {
            throw new IllegalArgumentException("Vous ne pouvez pas répondre à votre propre projet");
        }
        if (projet.getStatut() != ProjetStatus.PUBLIE) {
            throw new IllegalStateException("Ce projet ne reçoit plus de devis");
        }

        int version = 1;
        List<Devis> actifs = devisRepository.findByProjetIdAndPrestataireIdAndStatutIn(projet.getId(), prestataire.getId(), ACTIFS);
        for (Devis ancien : actifs) {
            if (ancien.getStatut() == DevisStatus.ACCEPTE_EN_ATTENTE) {
                throw new IllegalStateException("Votre devis est accepté : confirmez-le ou refusez-le avant d'en envoyer un autre");
            }
        }
        List<Devis> precedents = devisRepository.findByProjetIdAndPrestataireIdOrderByVersionDesc(projet.getId(), prestataire.getId());
        if (!precedents.isEmpty()) {
            version = precedents.get(0).getVersion() + 1;
        }
        for (Devis ancien : actifs) {
            ancien.setStatut(DevisStatus.REMPLACE);
        }

        Devis d = new Devis();
        d.setProjet(projet);
        d.setPrestataire(prestataire);
        d.setStatut(DevisStatus.ENVOYE);
        d.setVersion(version);
        d.setDelai(req.delai().trim());
        d.setCompris(req.compris());
        d.setNonCompris(req.nonCompris());
        d.setMessage(req.message());
        d.setCleEnvoi(req.cleEnvoi() != null && !req.cleEnvoi().isBlank() ? req.cleEnvoi() : null);
        int jours = req.validiteJours() != null ? req.validiteJours() : validiteJours;
        d.setValideJusquAu(Instant.now().plus(Duration.ofDays(jours)));
        long total = 0;
        int ordre = 0;
        for (DevisEtapeRequest e : req.etapes()) {
            DevisEtape etape = new DevisEtape();
            etape.setDevis(d);
            etape.setOrdre(++ordre);
            etape.setLibelle(e.libelle().trim());
            etape.setMontantFcfa(e.montantFcfa());
            etape.setDureeJours(e.dureeJours());
            d.getEtapes().add(etape);
            total += e.montantFcfa();
        }
        d.setMontantTotalFcfa(total);
        // DV-04 : avance demandee, plafonnee selon le niveau du prestataire (R-07, R-08).
        long materiaux = req.avanceMateriauxFcfa() == null ? 0 : req.avanceMateriauxFcfa();
        long mainOeuvre = req.avanceMainOeuvreFcfa() == null ? 0 : req.avanceMainOeuvreFcfa();
        d.setPlafondAvancePct(avanceService.verifier(prestataire, materiaux, mainOeuvre, total));
        d.setAvanceMateriauxFcfa(materiaux);
        d.setAvanceMainOeuvreFcfa(mainOeuvre);
        Devis saved = devisRepository.save(d);

        // C7 "Nouveau devis"
        notificationService.notifier(projet.getClient(), "Nouveau devis",
                Fiches.nom(prestataire) + " a répondu à " + projet.getTitre() + " : " + fcfa(total) + " FCFA, " + d.getDelai() + ".",
                "/devis/" + saved.getId());
        return saved;
    }

    public List<Devis> mesDevis(User prestataire) {
        return devisRepository.findByPrestataireIdOrderByCreatedAtDesc(prestataire.getId());
    }

    /** Le prestataire retire son devis tant qu'il n'est pas accepte (statut "Retire"). */
    @Transactional
    public Devis retirer(String devisId, User prestataire) {
        Devis d = getDevis(devisId);
        exigerPrestataire(d, prestataire);
        if (!EN_ATTENTE_DU_CLIENT.contains(d.getStatut())) {
            throw new IllegalStateException("Ce devis ne peut plus être retiré");
        }
        d.setStatut(DevisStatus.RETIRE);
        return devisRepository.save(d);
    }

    /**
     * Le prestataire confirme le devis accepte (RG-18) : le chantier est cree avec les etapes du
     * devis, la conversation du chantier s'ouvre, les autres devis du projet passent "Non retenu".
     */
    @Transactional
    public Devis confirmer(String devisId, User prestataire) {
        Devis d = getDevis(devisId);
        exigerPrestataire(d, prestataire);
        if (d.getStatut() != DevisStatus.ACCEPTE_EN_ATTENTE) {
            throw new IllegalStateException("Ce devis n'attend pas votre confirmation");
        }
        if (d.getEcheanceConfirmation() != null && d.getEcheanceConfirmation().isBefore(Instant.now())) {
            revenirAVu(d);
            throw new IllegalStateException("Le délai de confirmation est dépassé : le client a été prévenu");
        }
        Projet projet = d.getProjet();
        EscrowTransaction chantier = escrowService.creerChantierDepuisDevis(d);
        d.setStatut(DevisStatus.CONFIRME);
        d.setConfirmeLe(Instant.now());
        d.setEscrowTransactionId(chantier.getId());
        devisRepository.save(d);

        messagerieService.ouvrir(projet.getClient(), prestataire, projet);
        propositionService.rattacherIngenieurSuivi(projet);
        // DC-01 : contrat genere a partir du devis, a accepter par les deux parties.
        documentsService.genererContrat(chantier);

        for (Devis autre : devisRepository.findByProjetIdAndStatutIn(projet.getId(), ACTIFS)) {
            if (autre.getId().equals(d.getId())) {
                continue;
            }
            autre.setStatut(DevisStatus.NON_RETENU);
            devisRepository.save(autre);
            // C7 "Devis non retenu" : un message poli a chaque auteur.
            notificationService.notifier(autre.getPrestataire(), "Devis non retenu",
                    "Le client a choisi un autre devis pour " + projet.getTitre() + ". Merci pour votre réponse.",
                    "/projets/" + projet.getId());
        }
        // Le client est prevenu par la notification "Contrat a signer" (C7) : un evenement, une notification (R-19).
        return d;
    }

    /** Le prestataire ne peut finalement pas faire le travail : le client est prevenu. */
    @Transactional
    public Devis refuserAcceptation(String devisId, User prestataire) {
        Devis d = getDevis(devisId);
        exigerPrestataire(d, prestataire);
        if (d.getStatut() != DevisStatus.ACCEPTE_EN_ATTENTE) {
            throw new IllegalStateException("Ce devis n'attend pas votre réponse");
        }
        d.setStatut(DevisStatus.RETIRE);
        devisRepository.save(d);
        notificationService.notifier(d.getProjet().getClient(), "Devis non confirmé",
                Fiches.nom(prestataire) + " ne peut pas réaliser " + d.getProjet().getTitre()
                        + ". Vous pouvez accepter un autre devis.", "/projets/" + d.getProjet().getId() + "/devis");
        return d;
    }

    // ------------------------------------------------------------------ Cote client

    /**
     * "Devis recus" d'un projet, cote a cote (RG-16). L'ouverture par le client fait passer les
     * devis "Envoye" a "Vu" et previent le prestataire (C7 "Devis consulte").
     */
    @Transactional
    public List<DevisVue> devisDuProjet(String projetId, User client) {
        Projet projet = getProjet(projetId);
        exigerClient(projet, client);
        List<Devis> liste = devisRepository.findByProjetIdOrderByCreatedAtDesc(projetId).stream()
                .filter(d -> VISIBLES_DU_CLIENT.contains(d.getStatut()))
                .toList();
        liste.forEach(d -> marquerVu(d, client));
        return liste.stream().map(d -> vue(d, client)).toList();
    }

    /** Detail d'un devis : client du projet ou auteur du devis. */
    @Transactional
    public DevisVue detail(String devisId, User lecteur) {
        Devis d = getDevis(devisId);
        boolean estClient = d.getProjet().getClient().getId().equals(lecteur.getId());
        boolean estAuteur = d.getPrestataire().getId().equals(lecteur.getId());
        if (!estClient && !estAuteur) {
            throw new AccesRefuseException("Ce devis ne vous concerne pas");
        }
        if (estClient) {
            marquerVu(d, lecteur);
        }
        return vue(d, lecteur);
    }

    /**
     * "Accepter ce devis" (RG-17) apres le recapitulatif (GET /api/devis/{id}) : le devis passe
     * "Accepte, en attente" et le prestataire a 48 h pour confirmer. Un seul a la fois par projet.
     */
    @Transactional
    public DevisVue accepter(String devisId, User client) {
        Devis d = getDevis(devisId);
        Projet projet = d.getProjet();
        exigerClient(projet, client);
        if (projet.getStatut() != ProjetStatus.PUBLIE) {
            throw new IllegalStateException("Ce projet a déjà un prestataire ou n'est plus publié");
        }
        if (!EN_ATTENTE_DU_CLIENT.contains(d.getStatut())) {
            throw new IllegalStateException("Ce devis ne peut pas être accepté (" + d.getStatut() + ")");
        }
        if (d.getValideJusquAu().isBefore(Instant.now())) {
            d.setStatut(DevisStatus.EXPIRE);
            devisRepository.save(d);
            throw new IllegalStateException("Ce devis a expiré : demandez au prestataire de le renouveler");
        }
        boolean dejaUn = devisRepository.findByProjetIdAndStatutIn(projet.getId(),
                EnumSet.of(DevisStatus.ACCEPTE_EN_ATTENTE, DevisStatus.CONFIRME)).stream()
                .anyMatch(x -> !x.getId().equals(d.getId()));
        if (dejaUn) {
            throw new IllegalStateException("Vous avez déjà accepté un devis pour ce projet : attendez la réponse du prestataire");
        }
        d.setStatut(DevisStatus.ACCEPTE_EN_ATTENTE);
        d.setAccepteLe(Instant.now());
        d.setEcheanceConfirmation(Instant.now().plus(Duration.ofHours(delaiConfirmationHeures)));
        devisRepository.save(d);
        // C7 "Devis accepte"
        notificationService.notifier(d.getPrestataire(), "Devis accepté : confirmez",
                Fiches.prenomInitiale(client) + " a accepté votre devis pour " + projet.getTitre() + ".",
                "/devis/" + d.getId());
        return vue(d, client);
    }

    /** Le client revient sur son acceptation tant que le prestataire n'a pas confirme. */
    @Transactional
    public DevisVue annulerAcceptation(String devisId, User client) {
        Devis d = getDevis(devisId);
        exigerClient(d.getProjet(), client);
        if (d.getStatut() != DevisStatus.ACCEPTE_EN_ATTENTE) {
            throw new IllegalStateException("Ce devis n'est pas en attente de confirmation");
        }
        d.setStatut(DevisStatus.VU);
        d.setEcheanceConfirmation(null);
        devisRepository.save(d);
        notificationService.notifier(d.getPrestataire(), "Acceptation annulée",
                "Le client a annulé son acceptation de votre devis pour " + d.getProjet().getTitre() + ".",
                "/devis/" + d.getId());
        return vue(d, client);
    }

    /** Le client ecarte un devis ("Non retenu"), avec un message poli au prestataire. */
    @Transactional
    public DevisVue refuser(String devisId, User client) {
        Devis d = getDevis(devisId);
        exigerClient(d.getProjet(), client);
        if (!EN_ATTENTE_DU_CLIENT.contains(d.getStatut())) {
            throw new IllegalStateException("Ce devis ne peut plus être refusé");
        }
        d.setStatut(DevisStatus.NON_RETENU);
        devisRepository.save(d);
        notificationService.notifier(d.getPrestataire(), "Devis non retenu",
                "Le client n'a pas retenu votre devis pour " + d.getProjet().getTitre() + ". Merci pour votre réponse.",
                "/devis/" + d.getId());
        return vue(d, client);
    }

    // ------------------------------------------------------------------ Taches automatiques

    /** Devis dont la validite est depassee -> "Expire". */
    @Transactional
    public int expirer() {
        List<Devis> perimes = devisRepository.findByStatutInAndValideJusquAuBefore(EN_ATTENTE_DU_CLIENT, Instant.now());
        perimes.forEach(d -> d.setStatut(DevisStatus.EXPIRE));
        devisRepository.saveAll(perimes);
        return perimes.size();
    }

    /** Sans confirmation dans le delai, le devis revient a "Vu" et le client est prevenu (RG-17). */
    @Transactional
    public int confirmationsDepassees() {
        List<Devis> enRetard = devisRepository.findByStatutAndEcheanceConfirmationBefore(DevisStatus.ACCEPTE_EN_ATTENTE, Instant.now());
        enRetard.forEach(this::revenirAVu);
        return enRetard.size();
    }

    /** Previent les prestataires qui ont repondu qu'un projet a ete modifie (RG-12). */
    public void prevenirModification(Projet projet) {
        devisRepository.findByProjetIdAndStatutIn(projet.getId(), ACTIFS).stream()
                .map(Devis::getPrestataire)
                .distinct()
                .forEach(p -> notificationService.notifier(p, "Projet modifié",
                        "Le client a modifié le projet " + projet.getTitre() + ". Vérifiez que votre devis est toujours juste.",
                        "/projets/" + projet.getId()));
    }

    public boolean aUnDevisAccepte(String projetId) {
        return !devisRepository.findByProjetIdAndStatutIn(projetId,
                EnumSet.of(DevisStatus.ACCEPTE_EN_ATTENTE, DevisStatus.CONFIRME)).isEmpty();
    }

    /** Devis actifs d'un projet (retrait du projet par le client). */
    @Transactional
    public void cloturerPourRetrait(Projet projet) {
        for (Devis d : devisRepository.findByProjetIdAndStatutIn(projet.getId(), ACTIFS)) {
            d.setStatut(DevisStatus.NON_RETENU);
            devisRepository.save(d);
            notificationService.notifier(d.getPrestataire(), "Projet retiré",
                    "Le client a retiré le projet " + projet.getTitre() + ". Merci pour votre réponse.", "/devis/" + d.getId());
        }
    }

    /** Le devis actif d'un prestataire sur un projet (ecran du projet, cote prestataire). */
    public Devis monDevis(String projetId, User prestataire) {
        return devisRepository.findByProjetIdAndPrestataireIdOrderByVersionDesc(projetId, prestataire.getId()).stream()
                .findFirst().orElse(null);
    }

    public long nombreDevisRecus(String projetId) {
        return devisRepository.findByProjetIdOrderByCreatedAtDesc(projetId).stream()
                .filter(d -> VISIBLES_DU_CLIENT.contains(d.getStatut())).count();
    }

    // ------------------------------------------------------------------ Outils

    private void revenirAVu(Devis d) {
        d.setStatut(DevisStatus.VU);
        d.setEcheanceConfirmation(null);
        devisRepository.save(d);
        notificationService.notifier(d.getProjet().getClient(), "Pas de confirmation",
                Fiches.nom(d.getPrestataire()) + " n'a pas confirmé son devis pour " + d.getProjet().getTitre()
                        + " dans le délai. Vous pouvez accepter un autre devis.",
                "/projets/" + d.getProjet().getId() + "/devis");
    }

    private void marquerVu(Devis d, User client) {
        if (d.getStatut() == DevisStatus.ENVOYE) {
            d.setStatut(DevisStatus.VU);
            d.setVuLe(Instant.now());
            devisRepository.save(d);
            // C7 "Devis consulte"
            notificationService.notifier(d.getPrestataire(), "Devis consulté",
                    Fiches.prenomInitiale(client) + " a consulté votre devis pour " + d.getProjet().getTitre() + ".",
                    "/devis/" + d.getId());
        }
    }

    public DevisVue vue(Devis d, User lecteur) {
        User p = d.getPrestataire();
        long nombreAvis = notationRepository.countByNotePourIdAndMasqueFalse(p.getId());
        Double moyenne = nombreAvis > 0 ? p.getProfileScore() : null;
        long commission = d.getEtapes().stream()
                .mapToLong(e -> escrowService.calculerCommission(e.getMontantFcfa(), NiveauCommission.STANDARD))
                .sum();
        String conversationId = null;
        User autre = lecteur.getId().equals(p.getId()) ? d.getProjet().getClient() : p;
        if (!autre.getId().equals(lecteur.getId())) {
            conversationId = messagerieService.trouver(lecteur, autre, d.getProjet()).map(Conversation::getId).orElse(null);
        }
        return new DevisVue(d, Fiches.Personne.de(p), Fiches.libelleNote(moyenne, nombreAvis), moyenne, nombreAvis,
                commission, d.getMontantTotalFcfa() - commission, conversationId, avanceService.vue(d), depassement(d));
    }

    /** Point du rapport du 9/12 : un devis plus cher que le budget indicatif est signale, pas bloque. */
    static Long depassement(Devis d) {
        Long budget = d.getProjet().getBudgetEstimeFcfa();
        if (budget == null || budget <= 0 || d.getMontantTotalFcfa() == null || d.getMontantTotalFcfa() <= budget) {
            return null;
        }
        return d.getMontantTotalFcfa() - budget;
    }

    public Devis getDevis(String id) {
        return devisRepository.findById(id).orElseThrow(() -> new RessourceIntrouvableException("Devis introuvable"));
    }

    private Projet getProjet(String id) {
        return projetRepository.findById(id).orElseThrow(() -> new RessourceIntrouvableException("Projet introuvable"));
    }

    private static void exigerClient(Projet projet, User client) {
        if (!projet.getClient().getId().equals(client.getId())) {
            throw new AccesRefuseException("Ce projet appartient à un autre client");
        }
    }

    private static void exigerPrestataire(Devis d, User prestataire) {
        if (!d.getPrestataire().getId().equals(prestataire.getId())) {
            throw new AccesRefuseException("Ce devis appartient à un autre prestataire");
        }
    }

    static String fcfa(long montant) {
        return String.format(java.util.Locale.FRANCE, "%,d", montant).replace(' ', ' ').replace(' ', ' ');
    }
}
