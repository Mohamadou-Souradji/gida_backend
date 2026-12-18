package com.gidajari.service;

import com.gidajari.entity.Devis;
import com.gidajari.entity.DevisEtape;
import com.gidajari.entity.EscrowMilestone;
import com.gidajari.entity.EscrowTransaction;
import com.gidajari.entity.Jalon;
import com.gidajari.entity.Projet;
import com.gidajari.entity.User;
import com.gidajari.entity.enums.EscrowStatus;
import com.gidajari.entity.enums.JalonStatus;
import com.gidajari.entity.enums.KycLevel;
import com.gidajari.entity.enums.NiveauCommission;
import com.gidajari.entity.enums.OperateurMobileMoney;
import com.gidajari.entity.enums.ProfileType;
import com.gidajari.entity.enums.ProjetStatus;
import com.gidajari.dto.Fiches;
import com.gidajari.integration.MobileMoneyGateway;
import com.gidajari.repository.EscrowMilestoneRepository;
import com.gidajari.repository.EscrowTransactionRepository;
import com.gidajari.repository.JalonRepository;
import com.gidajari.repository.ProjetRepository;
import com.gidajari.repository.UserRepository;
import com.gidajari.service.exception.AccesRefuseException;
import com.gidajari.service.exception.RessourceIntrouvableException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Service Escrow - coeur du systeme de confiance financier.
 *
 * Regle n1 (Cahier des Charges) : les fonds transitent EXCLUSIVEMENT par le
 * compte de sequestre Gida Jari, jamais de paiement direct entre les parties.
 * Regle n2 : la commission est prelevee uniquement au moment de la
 * liberation effective des fonds au prestataire (commission differee).
 * Regle n3 : un jalon soumis sans action du client pendant 48h est
 * auto-valide (voir JalonAutoValidationScheduler) et ses fonds liberes.
 * Regle n4 : payer et recevoir des fonds exige un niveau KYC minimum.
 *
 * Machine a etats : DRAFT -> PENDING_PAYMENT -> FUNDED -> PARTIAL_RELEASE
 * -> COMPLETED (ou FUNDED/PARTIAL_RELEASE -> DISPUTED -> RESOLVED_CLIENT /
 * RESOLVED_PROVIDER / REFUNDED).
 *
 * Les fonds liberes sont credites sur le solde Gida Jari (walletBalance) du
 * prestataire, qui les retire ensuite vers son Mobile Money (CompteService).
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class EscrowService {

    /** Niveau KYC minimum pour alimenter un sequestre (client). */
    public static final KycLevel KYC_PAYEUR = KycLevel.NIVEAU_2_IDENTITE_DECLAREE;
    /** Niveau KYC minimum pour etre engage comme prestataire et recevoir des fonds. */
    public static final KycLevel KYC_BENEFICIAIRE = KycLevel.NIVEAU_3_PIECE_IDENTITE;

    private static final Set<EscrowStatus> ETATS_TERMINAUX = EnumSet.of(
            EscrowStatus.COMPLETED, EscrowStatus.RESOLVED_CLIENT,
            EscrowStatus.RESOLVED_PROVIDER, EscrowStatus.REFUNDED);

    private static final Set<EscrowStatus> ETATS_FINANCES = EnumSet.of(
            EscrowStatus.FUNDED, EscrowStatus.PARTIAL_RELEASE);

    private final EscrowTransactionRepository escrowTransactionRepository;
    private final EscrowMilestoneRepository milestoneRepository;
    private final ProjetRepository projetRepository;
    private final JalonRepository jalonRepository;
    private final UserRepository userRepository;
    private final KYCService kycService;
    private final NotificationService notificationService;
    private final AdminJournalService journal;
    private final MobileMoneyGateway mobileMoneyGateway;
    private final ModeDemonstration modeDemonstration;
    private final com.gidajari.repository.ContratRepository contratRepository;
    private final org.springframework.context.ApplicationEventPublisher evenements;

    /** Une etape vient d'etre validee ou renvoyee en correction : un proces-verbal est genere (DC-04). */
    public record EtapeDecidee(String chantierId, String jalonId, boolean validee, String motif, String auteurId,
                               boolean automatique) {}

    @Value("${gida-jari.escrow.commission.standard}")
    private double tauxStandard;

    @Value("${gida-jari.escrow.commission.premium}")
    private double tauxPremium;

    @Value("${gida-jari.escrow.commission.pro}")
    private double tauxPro;

    // ------------------------------------------------------------------
    // Creation et financement
    // ------------------------------------------------------------------

    /**
     * Le client engage un prestataire (artisan ou entreprise BTP) sur son projet :
     * cree le sequestre (DRAFT) avec une tranche (milestone) par jalon.
     */
    @Transactional
    public EscrowTransaction engager(String projetId, User client, String beneficiaireId, NiveauCommission niveau) {
        Projet projet = getProjet(projetId);
        exigerMemeUtilisateur(projet.getClient(), client, "Seul le client du projet peut engager un prestataire");
        if (!projet.isPublie()) {
            throw new IllegalStateException("Publiez le projet avant d'engager un prestataire");
        }
        kycService.exigerNiveau(client, KYC_PAYEUR);

        if (sequestreActif(projetId).isPresent()) {
            throw new IllegalStateException("Un prestataire est déjà engagé sur ce projet");
        }

        User beneficiaire = userRepository.findById(beneficiaireId)
                .orElseThrow(() -> new RessourceIntrouvableException("Prestataire introuvable: " + beneficiaireId));
        if (beneficiaire.getProfileType() != ProfileType.ARTISAN
                && beneficiaire.getProfileType() != ProfileType.ENTREPRISE_BTP) {
            throw new IllegalArgumentException("Le prestataire doit être un artisan ou une entreprise BTP");
        }
        kycService.exigerNiveau(beneficiaire, KYC_BENEFICIAIRE);

        List<Jalon> jalons = jalonRepository.findByProjetIdOrderByOrdreAsc(projetId);
        if (jalons.isEmpty()) {
            throw new IllegalStateException("Définissez au moins un jalon avant d'engager un prestataire");
        }
        if (jalons.stream().anyMatch(j -> j.getMontantFcfa() == null || j.getMontantFcfa() <= 0)) {
            throw new IllegalStateException("Chaque jalon doit avoir un montant positif");
        }

        EscrowTransaction t = new EscrowTransaction();
        t.setProjet(projet);
        t.setPayeur(client);
        t.setBeneficiaire(beneficiaire);
        t.setNiveauCommission(niveau != null ? niveau : NiveauCommission.STANDARD);
        t.setStatut(EscrowStatus.DRAFT);
        long total = 0;
        for (Jalon jalon : jalons) {
            EscrowMilestone m = new EscrowMilestone();
            m.setEscrowTransaction(t);
            m.setJalon(jalon);
            m.setMontantFcfa(jalon.getMontantFcfa());
            t.getMilestones().add(m);
            total += jalon.getMontantFcfa();
        }
        t.setMontantTotalFcfa(total);
        t.setUpdatedAt(Instant.now());
        EscrowTransaction saved = escrowTransactionRepository.save(t);

        notificationService.notifier(beneficiaire, "Nouvelle mission",
                "Vous êtes engagé sur le projet \"" + projet.getTitre() + "\" (" + total + " FCFA en séquestre après paiement).");
        return saved;
    }

    /**
     * Le prestataire a confirme un devis accepte (RG-18) : le chantier est cree avec les etapes
     * et les montants EXACTS du devis ("En attente du depot"). Les etapes que le client avait
     * pu definir lui-meme avant (ancien parcours) sont remplacees.
     * Aucune verification d'identite n'est exigee ici : elle l'est au versement (RG-09).
     */
    @Transactional
    public EscrowTransaction creerChantierDepuisDevis(Devis devis) {
        Projet projet = devis.getProjet();
        if (sequestreActif(projet.getId()).isPresent()) {
            throw new IllegalStateException("Un chantier existe déjà pour ce projet");
        }
        List<Jalon> anciens = jalonRepository.findByProjetIdOrderByOrdreAsc(projet.getId());
        projet.getJalons().removeAll(anciens);
        jalonRepository.deleteAll(anciens);

        EscrowTransaction t = new EscrowTransaction();
        t.setProjet(projet);
        t.setPayeur(projet.getClient());
        t.setBeneficiaire(devis.getPrestataire());
        t.setNiveauCommission(NiveauCommission.STANDARD);
        t.setStatut(EscrowStatus.DRAFT);
        t.setDevis(devis);
        t.setDelai(devis.getDelai());
        t.setAvanceMateriauxFcfa(devis.getAvanceMateriauxFcfa() == null ? 0L : devis.getAvanceMateriauxFcfa());
        t.setAvanceMainOeuvreFcfa(devis.getAvanceMainOeuvreFcfa() == null ? 0L : devis.getAvanceMainOeuvreFcfa());
        long avance = t.avanceFcfa();
        if (avance > 0) {
            // Etape 0 "Avance de demarrage" : deposee avec l'etape 1, versee sans preuve (R-07 a R-09).
            Jalon j = new Jalon();
            j.setProjet(projet);
            j.setOrdre(0);
            j.setLibelle("Avance de démarrage");
            j.setMontantFcfa(avance);
            projet.getJalons().add(j);
            jalonRepository.save(j);
            EscrowMilestone m = new EscrowMilestone();
            m.setEscrowTransaction(t);
            m.setJalon(j);
            m.setMontantFcfa(avance);
            m.setAvance(true);
            t.getMilestones().add(m);
        }
        List<Long> parts = AvanceService.remboursements(
                devis.getEtapes().stream().map(DevisEtape::getMontantFcfa).toList(), avance);
        int index = 0;
        long total = 0;
        for (DevisEtape e : devis.getEtapes()) {
            Jalon j = new Jalon();
            j.setProjet(projet);
            j.setOrdre(e.getOrdre());
            j.setLibelle(e.getLibelle());
            j.setMontantFcfa(e.getMontantFcfa());
            j.setDureeJours(e.getDureeJours());
            projet.getJalons().add(j);
            jalonRepository.save(j);

            EscrowMilestone m = new EscrowMilestone();
            m.setEscrowTransaction(t);
            m.setJalon(j);
            m.setMontantFcfa(e.getMontantFcfa());
            m.setAvanceRembourseeFcfa(parts.get(index++));
            t.getMilestones().add(m);
            total += e.getMontantFcfa();
        }
        t.setMontantTotalFcfa(total);
        t.setUpdatedAt(Instant.now());
        projet.setStatut(ProjetStatus.PRESTATAIRE_CHOISI);
        projetRepository.save(projet);
        return escrowTransactionRepository.save(t);
    }

    /**
     * Mode demonstration (D-04, RG-23) : "Simuler le depot" de l'etape suivante (ou de toutes)
     * sans argent reel ni numero de paiement. Reserve aux comptes de test.
     */
    @Transactional
    public EscrowTransaction simulerDepot(String transactionId, User client, boolean toutesLesEtapes) {
        EscrowTransaction t = getOrThrow(transactionId);
        exigerMemeUtilisateur(t.getPayeur(), client, "Seul le client du chantier peut déposer l'argent");
        modeDemonstration.exigerSimulationAutorisee(client);
        if (ETATS_TERMINAUX.contains(t.getStatut()) || t.getStatut() == EscrowStatus.PENDING_PAYMENT) {
            throw new IllegalStateException("Ce chantier n'attend pas de dépôt");
        }
        exigerContratSigne(t);
        List<EscrowMilestone> aDeposer = t.getMilestones().stream()
                .filter(m -> !m.isDepose() && m.getJalon() != null && m.getJalon().getStatut() != JalonStatus.ANNULE)
                .sorted(Comparator.comparing(m -> m.getJalon().getOrdre()))
                .toList();
        if (aDeposer.isEmpty()) {
            throw new IllegalStateException("L'argent de toutes les étapes est déjà sécurisé");
        }
        if (!toutesLesEtapes) {
            // L'avance se depose avec l'etape 1 (C8, etape 7).
            int n = aDeposer.get(0).isAvance() && aDeposer.size() > 1 ? 2 : 1;
            aDeposer = aDeposer.subList(0, n);
        }
        for (EscrowMilestone m : aDeposer) {
            m.setDepose(true);
            m.setDeposeLe(Instant.now());
            m.setDepotSimule(true);
        }
        if (t.getStatut() == EscrowStatus.DRAFT) {
            t.setStatut(EscrowStatus.FUNDED);
        }
        t.setUpdatedAt(Instant.now());
        long montant = aDeposer.stream().mapToLong(EscrowMilestone::aVerserFcfa).sum();
        // C7 "Argent depose" (R-04 : le prestataire est prevenu des le depot).
        notificationService.notifier(t.getBeneficiaire(), "Argent déposé",
                DevisService.fcfa(montant) + " FCFA déposés pour " + t.getProjet().getTitre() + ". Vous pouvez commencer.",
                "/chantiers/" + t.getId());
        // L'avance deposee part aussitot vers le prestataire (sequence de l'avance, etape 5).
        for (EscrowMilestone m : aDeposer) {
            if (m.isAvance()) {
                verserAvance(t, m);
            }
        }
        return escrowTransactionRepository.save(t);
    }

    /** Avance de demarrage deposee : elle est versee au prestataire sans preuve d'etape. */
    private void verserAvance(EscrowTransaction t, EscrowMilestone m) {
        Jalon j = m.getJalon();
        if (j != null && j.getStatut() != JalonStatus.VALIDE) {
            j.setStatut(JalonStatus.VALIDE);
            j.setValideLe(Instant.now());
            jalonRepository.save(j);
        }
        if (!t.getStatut().equals(EscrowStatus.FUNDED) && !t.getStatut().equals(EscrowStatus.PARTIAL_RELEASE)) {
            return;
        }
        crediterTranche(t, m);
        mettreAJourAvancement(t);
    }

    /** R-01 / DC-01 : aucun depot tant que le contrat n'est pas accepte par les deux parties. */
    private void exigerContratSigne(EscrowTransaction t) {
        contratRepository.findByEscrowTransactionId(t.getId()).ifPresent(c -> {
            if (c.getStatut() != com.gidajari.entity.enums.ContratStatus.SIGNE) {
                throw new IllegalStateException("Le contrat doit être accepté par les deux parties avant le dépôt de l'argent");
            }
        });
    }

    /** DRAFT -> PENDING_PAYMENT : le client paie par Mobile Money vers le compte de sequestre. */
    @Transactional
    public EscrowTransaction payer(String transactionId, User client, OperateurMobileMoney operateur, String numero) {
        EscrowTransaction t = getOrThrow(transactionId);
        exigerMemeUtilisateur(t.getPayeur(), client, "Seul le client payeur peut alimenter ce séquestre");
        exigerEtat(t, EscrowStatus.DRAFT);
        kycService.exigerNiveau(client, KYC_PAYEUR);
        exigerContratSigne(t);

        t.setStatut(EscrowStatus.PENDING_PAYMENT);
        t.setOperateurMobileMoney(operateur.name());
        t.setNumeroPayeur(numero);
        t.setUpdatedAt(Instant.now());

        MobileMoneyGateway.Resultat res = mobileMoneyGateway.initierCollecte(
                operateur, numero, t.getMontantTotalFcfa(), "Séquestre projet " + t.getProjet().getTitre());
        t.setReferencePaiement(res.reference());
        if (res.confirme()) {
            financer(t);
        }
        return escrowTransactionRepository.save(t);
    }

    /** Callback operateur Mobile Money : PENDING_PAYMENT -> FUNDED (succes) ou -> DRAFT (echec). */
    @Transactional
    public EscrowTransaction confirmerPaiementOperateur(String reference, boolean succes) {
        EscrowTransaction t = escrowTransactionRepository.findByReferencePaiement(reference)
                .orElseThrow(() -> new RessourceIntrouvableException("Paiement inconnu: " + reference));
        exigerEtat(t, EscrowStatus.PENDING_PAYMENT);
        if (succes) {
            financer(t);
        } else {
            t.setStatut(EscrowStatus.DRAFT);
            t.setUpdatedAt(Instant.now());
            notificationService.notifier(t.getPayeur(), "Paiement échoué",
                    "Le paiement Mobile Money n'a pas abouti. Vous pouvez réessayer.");
        }
        return escrowTransactionRepository.save(t);
    }

    /** PENDING_PAYMENT -> FUNDED. Methode historique conservee (utile aux tests et a l'administration). */
    @Transactional
    public EscrowTransaction confirmerFinancement(String transactionId) {
        EscrowTransaction t = getOrThrow(transactionId);
        exigerEtat(t, EscrowStatus.PENDING_PAYMENT);
        financer(t);
        return escrowTransactionRepository.save(t);
    }

    private void financer(EscrowTransaction t) {
        // Paiement Mobile Money global : l'argent de toutes les etapes est depose.
        t.getMilestones().forEach(m -> {
            if (!m.isDepose()) {
                m.setDepose(true);
                m.setDeposeLe(Instant.now());
            }
        });
        t.setStatut(EscrowStatus.FUNDED);
        t.setUpdatedAt(Instant.now());
        notificationService.notifier(t.getPayeur(), "Argent déposé",
                DevisService.fcfa(t.montantDeposeFcfa()) + " FCFA déposés pour " + t.getProjet().getTitre()
                        + ". Ils sont versés étape par étape, après votre validation.", "/chantiers/" + t.getId());
        notificationService.notifier(t.getBeneficiaire(), "Argent déposé",
                DevisService.fcfa(t.montantDeposeFcfa()) + " FCFA déposés pour " + t.getProjet().getTitre()
                        + ". Vous pouvez commencer.", "/chantiers/" + t.getId());
        t.getMilestones().stream().filter(EscrowMilestone::isAvance).forEach(m -> verserAvance(t, m));
    }

    // ------------------------------------------------------------------
    // Jalons : preuve, validation, rejet
    // ------------------------------------------------------------------

    /** Le prestataire engage soumet sa preuve photo geolocalisee : A_FAIRE/REJETE -> SOUMIS. */
    @Transactional
    public Jalon soumettrePreuve(String jalonId, User prestataire, String photoUrl, Double latitude, Double longitude) {
        Jalon jalon = getJalon(jalonId);
        EscrowTransaction t = sequestreDuJalon(jalon);
        exigerMemeUtilisateur(t.getBeneficiaire(), prestataire, "Seul le prestataire engagé peut soumettre une preuve");
        if (jalon.getOrdre() != null && jalon.getOrdre() == 0) {
            throw new IllegalStateException("L'avance de démarrage n'a pas de preuve d'étape");
        }
        if (!ETATS_FINANCES.contains(t.getStatut())) {
            throw new IllegalStateException("Le séquestre n'est pas alimenté (état " + t.getStatut() + ")");
        }
        if (jalon.getStatut() != JalonStatus.A_FAIRE && jalon.getStatut() != JalonStatus.REJETE) {
            throw new IllegalStateException("Ce jalon est déjà " + jalon.getStatut());
        }
        EscrowMilestone tranche = trancheDuJalon(t, jalon);
        if (!tranche.isDepose()) {
            throw new IllegalStateException("L'argent de l'étape " + jalon.getOrdre()
                    + " n'est pas encore sécurisé : ne commencez pas avant le message « Argent sécurisé ».");
        }
        jalon.setPreuvePhotoUrls(photoUrl);
        jalon.setLatitude(latitude);
        jalon.setLongitude(longitude);
        jalon.setStatut(JalonStatus.SOUMIS);
        jalon.setSoumisLe(Instant.now());
        jalon.setCommentaireClient(null);
        jalonRepository.save(jalon);

        String texte = Fiches.nom(t.getBeneficiaire()) + " a envoyé la preuve de l'étape " + jalon.getOrdre()
                + " (" + jalon.getLibelle() + ").";
        notificationService.notifier(t.getPayeur(), "Étape à valider", texte, "/chantiers/" + t.getId());
        if (t.getIngenieurSuivi() != null) {
            notificationService.notifier(t.getIngenieurSuivi(), "Étape à vérifier", texte, "/chantiers/" + t.getId());
        }
        return jalon;
    }

    /** Le client valide un jalon soumis : SOUMIS -> VALIDE et liberation de la tranche. */
    @Transactional
    public Jalon validerJalon(String jalonId, User client) {
        Jalon jalon = getJalon(jalonId);
        EscrowTransaction t = sequestreDuJalon(jalon);
        exigerMemeUtilisateur(t.getPayeur(), client, "Seul le client du projet peut valider ce jalon");
        if (jalon.getStatut() != JalonStatus.SOUMIS) {
            throw new IllegalStateException("Seul un jalon SOUMIS peut être validé (état " + jalon.getStatut() + ")");
        }
        marquerValideEtLiberer(jalon, t);
        evenements.publishEvent(new EtapeDecidee(t.getId(), jalon.getId(), true, null, client.getId(), false));
        return jalon;
    }

    /** Le client rejette la preuve : SOUMIS -> REJETE (le prestataire peut resoumettre). */
    @Transactional
    public Jalon rejeterJalon(String jalonId, User client, String motif) {
        Jalon jalon = getJalon(jalonId);
        EscrowTransaction t = sequestreDuJalon(jalon);
        exigerMemeUtilisateur(t.getPayeur(), client, "Seul le client du projet peut rejeter ce jalon");
        if (jalon.getStatut() != JalonStatus.SOUMIS) {
            throw new IllegalStateException("Seul un jalon SOUMIS peut être rejeté");
        }
        jalon.setStatut(JalonStatus.REJETE);
        jalon.setCommentaireClient(motif);
        jalonRepository.save(jalon);
        evenements.publishEvent(new EtapeDecidee(t.getId(), jalon.getId(), false, motif, client.getId(), false));
        notificationService.notifier(t.getBeneficiaire(), "Correction demandée",
                "Le client demande une correction pour l'étape " + jalon.getOrdre() + " : " + motif + ".",
                "/chantiers/" + t.getId());
        return jalon;
    }

    /** Regle n3 - appele par la tache planifiee pour un jalon SOUMIS depuis plus de 48h. */
    @Transactional
    public void autoValider(Jalon jalonDetache) {
        Jalon jalon = jalonRepository.findById(jalonDetache.getId()).orElse(null);
        if (jalon == null || jalon.getStatut() != JalonStatus.SOUMIS) {
            return;
        }
        Optional<EscrowMilestone> m = milestoneRepository.findByJalonId(jalon.getId());
        if (m.isPresent() && ETATS_FINANCES.contains(m.get().getEscrowTransaction().getStatut())) {
            marquerValideEtLiberer(jalon, m.get().getEscrowTransaction());
            evenements.publishEvent(new EtapeDecidee(m.get().getEscrowTransaction().getId(), jalon.getId(), true,
                    null, null, true));
            log.info("Jalon {} auto-valide (48h sans action du client), fonds liberes", jalon.getId());
        } else {
            // Sequestre en litige ou absent : on ne libere rien, le jalon reste en attente d'arbitrage.
            log.warn("Jalon {} non auto-valide : sequestre absent ou non finance", jalon.getId());
        }
    }

    private void marquerValideEtLiberer(Jalon jalon, EscrowTransaction t) {
        jalon.setStatut(JalonStatus.VALIDE);
        jalon.setValideLe(Instant.now());
        jalonRepository.save(jalon);
        libererTranche(t, trancheDuJalon(t, jalon));
    }

    EscrowMilestone trancheDuJalon(EscrowTransaction t, Jalon jalon) {
        return t.getMilestones().stream()
                .filter(x -> x.getJalon() != null && x.getJalon().getId().equals(jalon.getId()))
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("Aucune tranche de séquestre pour ce jalon"));
    }

    // ------------------------------------------------------------------
    // Liberation des fonds (commission differee)
    // ------------------------------------------------------------------

    /**
     * FUNDED / PARTIAL_RELEASE -> PARTIAL_RELEASE ou COMPLETED : libere une tranche
     * au prestataire apres calcul et prelevement de la commission (regle n2).
     */
    @Transactional
    public EscrowTransaction libererTranche(EscrowTransaction t, EscrowMilestone milestone) {
        if (!ETATS_FINANCES.contains(t.getStatut())) {
            throw new IllegalStateException("Impossible de liberer une tranché : séquestre en état " + t.getStatut());
        }
        crediterTranche(t, milestone);
        return mettreAJourAvancement(t);
    }

    /** PARTIAL_RELEASE, ou COMPLETED quand chaque etape est versee ou annulee par mediation. */
    EscrowTransaction mettreAJourAvancement(EscrowTransaction t) {
        boolean toutRegle = !t.getMilestones().isEmpty() && t.getMilestones().stream().allMatch(m -> m.isLibere()
                || (m.getJalon() != null && m.getJalon().getStatut() == JalonStatus.ANNULE));
        boolean unVersement = t.getMilestones().stream().anyMatch(EscrowMilestone::isLibere);
        if (toutRegle) {
            t.setStatut(EscrowStatus.COMPLETED);
        } else if (unVersement) {
            t.setStatut(EscrowStatus.PARTIAL_RELEASE);
        }
        t.setUpdatedAt(Instant.now());
        if (t.getStatut() == EscrowStatus.COMPLETED) {
            Projet projet = t.getProjet();
            projet.setStatut(ProjetStatus.TERMINE);
            projetRepository.save(projet);
            notificationService.notifier(t.getPayeur(), "Chantier terminé",
                    "Votre chantier " + projet.getTitre() + " est terminé. Donnez votre avis sur "
                            + Fiches.nom(t.getBeneficiaire()) + " : il aidera d'autres clients.", "/chantiers/" + t.getId());
        }
        return escrowTransactionRepository.save(t);
    }

    /** Verse l'etape, moins ce qui a ete rembourse au client par une mediation (partage). */
    void crediterTranche(EscrowTransaction t, EscrowMilestone milestone) {
        long rembourse = milestone.getRembourseFcfa() != null ? milestone.getRembourseFcfa() : 0L;
        crediterTranche(t, milestone, milestone.aVerserFcfa() - rembourse);
    }

    /**
     * Verse {@code montant} (avant commission) au prestataire pour cette etape. Sans le badge
     * "Identite verifiee", l'etape reste validee mais le versement attend (RG-09).
     */
    void crediterTranche(EscrowTransaction t, EscrowMilestone milestone, long montant) {
        if (milestone.isLibere() || !milestone.isDepose()) {
            return;
        }
        User beneficiaire = t.getBeneficiaire();
        if (!Fiches.identiteVerifiee(beneficiaire)) {
            if (!milestone.isVersementEnAttente()) {
                milestone.setVersementEnAttente(true);
                notificationService.notifier(beneficiaire, "Versement en attente",
                        "Étape " + numero(milestone) + " validée. Le versement partira dès que votre pièce d'identité sera validée.",
                        "/compte/kyc");
            }
            return;
        }
        milestone.setVersementEnAttente(false);
        long commission = calculerCommission(montant, t.getNiveauCommission());
        long net = montant - commission;

        milestone.setCommissionFcfa(commission);
        milestone.setMontantNetFcfa(net);
        milestone.setLibere(true);
        milestone.setLibereLe(Instant.now());

        t.setMontantLibereFcfa(t.getMontantLibereFcfa() + montant);

        beneficiaire.setWalletBalance(beneficiaire.getWalletBalance() + net);
        userRepository.save(beneficiaire);

        String quoi = milestone.isAvance() ? "l'avance de démarrage" : "l'étape " + numero(milestone)
                + (milestone.getJalon() != null ? " (" + milestone.getJalon().getLibelle() + ")" : "");
        notificationService.notifier(beneficiaire, milestone.isAvance() ? "Avance versée" : "Étape payée",
                DevisService.fcfa(net) + " FCFA versés pour " + quoi + " (commission Gida Jari "
                        + DevisService.fcfa(commission) + " FCFA).", "/chantiers/" + t.getId());
    }

    private static Integer numero(EscrowMilestone m) {
        return m.getJalon() != null ? m.getJalon().getOrdre() : null;
    }

    /** RG-09 : a la validation de la piece d'identite, les versements retenus partent. */
    @org.springframework.context.event.EventListener
    @Transactional
    public void surVerificationAccordee(KYCService.VerificationAccordee e) {
        if (e.niveau().ordinal() < KycLevel.NIVEAU_3_PIECE_IDENTITE.ordinal()) {
            return;
        }
        for (EscrowTransaction t : escrowTransactionRepository.findByBeneficiaireIdOrderByCreatedAtDesc(e.userId())) {
            boolean change = false;
            for (EscrowMilestone m : t.getMilestones()) {
                if (m.isVersementEnAttente() && !m.isLibere()) {
                    crediterTranche(t, m);
                    change = true;
                }
            }
            if (change) {
                mettreAJourAvancement(t);
            }
        }
    }

    /** Commission plateforme selon le niveau (Standard 2% / Premium 1.5% / Pro 1%). */
    public long calculerCommission(long montantFcfa, NiveauCommission niveau) {
        double taux = switch (niveau) {
            case STANDARD -> tauxStandard;
            case PREMIUM -> tauxPremium;
            case PRO -> tauxPro;
        };
        return Math.round(montantFcfa * taux);
    }

    // ------------------------------------------------------------------
    // Litiges (mediation)
    // ------------------------------------------------------------------

    /** FUNDED / PARTIAL_RELEASE -> DISPUTED, a l'initiative du client ou du prestataire. */
    @Transactional
    public EscrowTransaction ouvrirLitige(String transactionId, User demandeur, String motif) {
        EscrowTransaction t = getOrThrow(transactionId);
        boolean estPartie = memeId(t.getPayeur(), demandeur) || memeId(t.getBeneficiaire(), demandeur);
        if (!estPartie) {
            throw new AccesRefuseException("Seules les parties du contrat peuvent ouvrir un litige");
        }
        if (!ETATS_FINANCES.contains(t.getStatut())) {
            throw new IllegalStateException("Un litige ne peut être ouvert que sur un séquestre alimenté (état " + t.getStatut() + ")");
        }
        t.setStatut(EscrowStatus.DISPUTED);
        t.setMotifLitige(motif);
        t.setLitigeOuvertPar(demandeur);
        t.setUpdatedAt(Instant.now());
        // Les jalons en attente de validation sont geles (plus d'auto-validation pendant le litige).
        jalonRepository.findByProjetIdOrderByOrdreAsc(t.getProjet().getId()).stream()
                .filter(j -> j.getStatut() == JalonStatus.SOUMIS)
                .forEach(j -> {
                    j.setStatut(JalonStatus.LITIGE);
                    jalonRepository.save(j);
                });

        User autrePartie = memeId(t.getPayeur(), demandeur) ? t.getBeneficiaire() : t.getPayeur();
        notificationService.notifier(autrePartie, "Litige ouvert",
                "Un litige a été ouvert sur \"" + t.getProjet().getTitre() + "\" : " + motif);
        return escrowTransactionRepository.save(t);
    }

    /**
     * Arbitrage par un administrateur : DISPUTED -> RESOLVED_PROVIDER (le reste est
     * libere au prestataire, commission comprise), RESOLVED_CLIENT ou REFUNDED
     * (le reste non libere est rembourse sur le solde Gida Jari du client).
     */
    @Transactional
    public EscrowTransaction resoudreLitige(String transactionId, EscrowStatus resolution, User admin, String commentaire) {
        EscrowTransaction t = getOrThrow(transactionId);
        exigerEtat(t, EscrowStatus.DISPUTED);
        if (resolution != EscrowStatus.RESOLVED_CLIENT
                && resolution != EscrowStatus.RESOLVED_PROVIDER
                && resolution != EscrowStatus.REFUNDED) {
            throw new IllegalArgumentException("Resolution invalide: " + resolution);
        }

        if (resolution == EscrowStatus.RESOLVED_PROVIDER) {
            t.getMilestones().stream().filter(m -> !m.isLibere()).forEach(m -> crediterTranche(t, m));
            jalonRepository.findByProjetIdOrderByOrdreAsc(t.getProjet().getId()).stream()
                    .filter(j -> j.getStatut() != JalonStatus.VALIDE)
                    .forEach(j -> {
                        j.setStatut(JalonStatus.VALIDE);
                        j.setValideLe(Instant.now());
                        jalonRepository.save(j);
                    });
        } else {
            long reste = t.getMontantTotalFcfa() - t.getMontantLibereFcfa();
            if (reste > 0) {
                User client = t.getPayeur();
                client.setWalletBalance(client.getWalletBalance() + reste);
                userRepository.save(client);
                notificationService.notifier(client, "Remboursement",
                        reste + " FCFA remboursés sur votre solde Gida Jari.");
            }
        }

        t.setStatut(resolution);
        t.setUpdatedAt(Instant.now());
        journal.journaliser(admin, "LITIGE_RESOLU", "EscrowTransaction", t.getId(),
                resolution + (commentaire != null ? " - " + commentaire : ""));
        String message = "Le litige sur \"" + t.getProjet().getTitre() + "\" a été tranché : " + resolution
                + (commentaire != null ? " (" + commentaire + ")" : "");
        notificationService.notifier(t.getPayeur(), "Litige tranché", message);
        notificationService.notifier(t.getBeneficiaire(), "Litige tranché", message);
        return escrowTransactionRepository.save(t);
    }

    // ------------------------------------------------------------------
    // Lectures
    // ------------------------------------------------------------------

    /** Sequestre en cours (non termine) d'un projet, s'il existe. */
    public Optional<EscrowTransaction> sequestreActif(String projetId) {
        return escrowTransactionRepository.findByProjetIdOrderByCreatedAtDesc(projetId).stream()
                .filter(t -> !ETATS_TERMINAUX.contains(t.getStatut()))
                .findFirst();
    }

    /** Dernier sequestre (actif ou termine) d'un projet. */
    public Optional<EscrowTransaction> dernierSequestre(String projetId) {
        return escrowTransactionRepository.findByProjetIdOrderByCreatedAtDesc(projetId).stream().findFirst();
    }

    public List<EscrowTransaction> missionsDe(String beneficiaireId) {
        return escrowTransactionRepository.findByBeneficiaireIdOrderByCreatedAtDesc(beneficiaireId);
    }

    public List<EscrowTransaction> litigesOuverts() {
        return escrowTransactionRepository.findByStatutOrderByUpdatedAtAsc(EscrowStatus.DISPUTED);
    }

    public EscrowTransaction getOrThrow(String id) {
        return escrowTransactionRepository.findById(id)
                .orElseThrow(() -> new RessourceIntrouvableException("Transaction escrow introuvable: " + id));
    }

    // ------------------------------------------------------------------
    // Utilitaires
    // ------------------------------------------------------------------

    private EscrowTransaction sequestreDuJalon(Jalon jalon) {
        return milestoneRepository.findByJalonId(jalon.getId())
                .map(EscrowMilestone::getEscrowTransaction)
                .orElseThrow(() -> new IllegalStateException("Aucun prestataire n'est engagé sur ce jalon"));
    }

    private Projet getProjet(String projetId) {
        return projetRepository.findById(projetId)
                .orElseThrow(() -> new RessourceIntrouvableException("Projet introuvable: " + projetId));
    }

    private Jalon getJalon(String jalonId) {
        return jalonRepository.findById(jalonId)
                .orElseThrow(() -> new RessourceIntrouvableException("Jalon introuvable: " + jalonId));
    }

    private void exigerEtat(EscrowTransaction t, EscrowStatus attendu) {
        if (t.getStatut() != attendu) {
            throw new IllegalStateException("Transition invalide: attendu " + attendu + ", trouve " + t.getStatut());
        }
    }

    private static boolean memeId(User a, User b) {
        return a != null && b != null && a.getId().equals(b.getId());
    }

    private static void exigerMemeUtilisateur(User attendu, User acteur, String message) {
        if (!memeId(attendu, acteur)) {
            throw new AccesRefuseException(message);
        }
    }
}
