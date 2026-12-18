package com.gidajari.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.gidajari.dto.Documents.*;
import com.gidajari.dto.Fiches;
import com.gidajari.entity.*;
import com.gidajari.entity.enums.*;
import com.gidajari.repository.*;
import com.gidajari.service.exception.AccesRefuseException;
import com.gidajari.service.exception.RessourceIntrouvableException;
import lombok.extern.slf4j.Slf4j;
import org.hibernate.Hibernate;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.event.EventListener;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.Year;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.*;

/**
 * Contrats, avenants, proces-verbaux et conditions generales (plan du 7 decembre 2026, partie 5).
 *
 * DC-01 : a la confirmation du devis, un contrat est genere a partir des donnees deja saisies
 * (CT-01 entreprise BTP, CT-02 artisan), accepte par les deux parties ; aucun depot avant.
 * DC-03 : avenant propose par une partie, accepte par l'autre (R-12).
 * DC-04 : proces-verbal a chaque validation ou correction d'etape (CT-10) et a la reception (CT-11).
 * DC-07 : conditions generales en versions ; chaque contrat garde la sienne (R-20).
 *
 * La signature par code SMS (DC-02) viendra en version alpha : en 0.9, chaque partie accepte par
 * un bouton, date et heure archivees.
 */
@Slf4j
@Service
public class DocumentsService implements ApplicationRunner {

    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd/MM/yyyy").withZone(ZoneId.of("Africa/Niamey"));
    private static final Set<EscrowStatus> TERMINES = EnumSet.of(EscrowStatus.COMPLETED, EscrowStatus.RESOLVED_CLIENT,
            EscrowStatus.RESOLVED_PROVIDER, EscrowStatus.REFUNDED);

    private final ContratRepository contratRepository;
    private final AvenantRepository avenantRepository;
    private final ProcesVerbalRepository pvRepository;
    private final ConditionsGeneralesRepository cgRepository;
    private final EscrowTransactionRepository escrowTransactionRepository;
    private final JalonRepository jalonRepository;
    private final UserRepository userRepository;
    private final NotificationService notificationService;
    private final AvanceService avanceService;
    private final ModeDemonstration modeDemonstration;
    private final ObjectMapper json;
    private final double tauxStandard;
    private final int heuresValidation;
    private final int delaiMediationHeures;
    private final int delaiDemarrageJours;

    public DocumentsService(ContratRepository contratRepository, AvenantRepository avenantRepository,
                            ProcesVerbalRepository pvRepository, ConditionsGeneralesRepository cgRepository,
                            EscrowTransactionRepository escrowTransactionRepository, JalonRepository jalonRepository,
                            UserRepository userRepository, NotificationService notificationService,
                            AvanceService avanceService, ModeDemonstration modeDemonstration, ObjectMapper json,
                            @Value("${gida-jari.escrow.commission.standard}") double tauxStandard,
                            @Value("${gida-jari.jalon.auto-validation-heures:48}") int heuresValidation,
                            @Value("${gida-jari.reclamation.delai-mediation-heures:72}") int delaiMediationHeures,
                            @Value("${gida-jari.avance.delai-demarrage-jours:7}") int delaiDemarrageJours) {
        this.contratRepository = contratRepository;
        this.avenantRepository = avenantRepository;
        this.pvRepository = pvRepository;
        this.cgRepository = cgRepository;
        this.escrowTransactionRepository = escrowTransactionRepository;
        this.jalonRepository = jalonRepository;
        this.userRepository = userRepository;
        this.notificationService = notificationService;
        this.avanceService = avanceService;
        this.modeDemonstration = modeDemonstration;
        this.json = json;
        this.tauxStandard = tauxStandard;
        this.heuresValidation = heuresValidation;
        this.delaiMediationHeures = delaiMediationHeures;
        this.delaiDemarrageJours = delaiDemarrageJours;
    }

    // ================================================================== Conditions generales (DC-07)

    /** Au demarrage : la version 1.0 est creee si la table est vide. */
    @Override
    @Transactional
    public void run(ApplicationArguments args) throws Exception {
        if (cgRepository.count() > 0) {
            return;
        }
        String texte = new String(new ClassPathResource("conditions-generales/v1.0.md").getInputStream().readAllBytes(),
                StandardCharsets.UTF_8);
        ConditionsGenerales cg = new ConditionsGenerales();
        cg.setVersion("1.0");
        cg.setTitre("Conditions générales d'utilisation et du paiement par étapes");
        cg.setContenu(texte);
        cg.setResume(String.join("\n",
                "Gida Jari met en relation et garde les preuves ; elle n'est pas partie à votre contrat de travaux.",
                "Aucun chantier sans devis accepté et confirmé ; aucune étape avant le dépôt de son argent.",
                "L'argent est versé étape par étape, après votre validation ; la commission est payée par le prestataire.",
                "Une réclamation ne bloque que l'étape contestée ; la médiation de Gida Jari décide par écrit.",
                "Vos numéros restent masqués jusqu'à l'acceptation d'un devis ; vous pouvez demander la suppression de vos données."));
        cgRepository.save(cg);
        log.info("Conditions generales 1.0 creees");
    }

    public ConditionsGenerales courantes() {
        return cgRepository.findFirstByOrderByEnVigueurLeDesc()
                .orElseThrow(() -> new IllegalStateException("Aucune condition générale en vigueur"));
    }

    public ConditionsVue vueCourantes() {
        return vue(courantes());
    }

    public ConditionsVue vueVersion(String version) {
        return vue(cgRepository.findById(version).orElseThrow(() -> new RessourceIntrouvableException("Version introuvable")));
    }

    private static ConditionsVue vue(ConditionsGenerales c) {
        return new ConditionsVue(c.getVersion(), c.getTitre(), c.getContenu(), c.getResume(), c.getEnVigueurLe());
    }

    public boolean aAccepteCourantes(User u) {
        return courantes().getVersion().equals(u.getCgVersion());
    }

    @Transactional
    public User accepterConditions(User u, String version) {
        ConditionsGenerales c = courantes();
        if (version != null && !version.isBlank() && !c.getVersion().equals(version)) {
            throw new IllegalStateException("Une nouvelle version des conditions générales est en vigueur : relisez-la");
        }
        u.setCgVersion(c.getVersion());
        u.setCgAccepteesLe(Instant.now());
        return userRepository.save(u);
    }

    // ================================================================== Contrat (DC-01)

    /** Genere le contrat d'un chantier issu d'un devis confirme. Idempotent. */
    @Transactional
    public Contrat genererContrat(EscrowTransaction t) {
        Optional<Contrat> deja = contratRepository.findByEscrowTransactionId(t.getId());
        if (deja.isPresent()) {
            return deja.get();
        }
        Devis devis = t.getDevis();
        User client = t.getPayeur(), prestataire = t.getBeneficiaire();
        boolean artisan = prestataire.getProfileType() == ProfileType.ARTISAN;
        String type = artisan ? "CT-02" : "CT-01";
        String numero = "GJ-C-" + Year.now(ZoneId.of("Africa/Niamey")) + "-" + String.format("%06d", pvRepository.prochainNumero());
        ConditionsGenerales cg = courantes();

        Map<String, Object> c = new LinkedHashMap<>();
        c.put("numero", numero);
        c.put("type", type);
        c.put("titre", artisan ? "Contrat de travaux simplifié" : "Contrat de travaux par étapes");
        c.put("genereLe", Instant.now().toString());
        c.put("cgVersion", cg.getVersion());
        c.put("client", partie(client, "Le client (maître d'ouvrage)"));
        c.put("prestataire", partie(prestataire, artisan ? "L'artisan" : "L'entreprise"));
        Projet p = t.getProjet();
        Map<String, Object> objet = new LinkedHashMap<>();
        objet.put("titre", p.getTitre());
        objet.put("typeTravaux", p.getTypeProjet());
        objet.put("lieu", p.getLocalisation());
        objet.put("description", p.getDescription());
        c.put("objet", objet);

        List<Map<String, Object>> etapes = new ArrayList<>();
        t.getMilestones().stream().filter(m -> !m.isAvance() && m.getJalon() != null)
                .sorted(Comparator.comparing(m -> m.getJalon().getOrdre()))
                .forEach(m -> {
                    Map<String, Object> e = new LinkedHashMap<>();
                    e.put("numero", m.getJalon().getOrdre());
                    e.put("libelle", m.getJalon().getLibelle());
                    e.put("montantFcfa", m.getMontantFcfa());
                    e.put("dureeJours", m.getJalon().getDureeJours());
                    e.put("avanceRembourseeFcfa", m.getAvanceRembourseeFcfa());
                    e.put("aDeposerFcfa", m.aVerserFcfa());
                    e.put("preuveAttendue", "Photos de l'étape terminée, prises sur le chantier");
                    etapes.add(e);
                });
        c.put("etapes", etapes);
        c.put("prixTotalFcfa", t.getMontantTotalFcfa());
        c.put("delai", t.getDelai());
        c.put("compris", devis != null ? devis.getCompris() : null);
        c.put("nonCompris", devis != null ? devis.getNonCompris() : null);

        long avance = t.avanceFcfa();
        if (avance > 0) {
            Map<String, Object> a = new LinkedHashMap<>();
            a.put("montantFcfa", avance);
            a.put("materiauxFcfa", t.getAvanceMateriauxFcfa());
            a.put("mainOeuvreFcfa", t.getAvanceMainOeuvreFcfa());
            a.put("pourcentage", Math.round(avance * 1000.0 / t.getMontantTotalFcfa()) / 10.0);
            a.put("plafondPct", devis != null ? devis.getPlafondAvancePct() : null);
            a.put("delaiDemarrageJours", delaiDemarrageJours);
            a.put("versement", "Déposée avec l'étape 1, puis versée au prestataire sur son numéro vérifié.");
            a.put("remboursement", "Une part de l'avance est retenue sur chaque étape payée, en proportion de son montant, jusqu'à zéro.");
            c.put("avance", a);
        }
        Map<String, Object> commission = new LinkedHashMap<>();
        commission.put("taux", tauxStandard * 100);
        commission.put("payeePar", "Payée par le prestataire au moment de chaque versement ; le client ne paie que le prix convenu.");
        c.put("commission", commission);
        c.put("clauses", clauses(artisan, avance > 0));
        c.put("garde", "Les fonds sont gardés chez un établissement agréé, sur un compte séparé des fonds de Gida Jari, "
                + "et versés au prestataire étape par étape, après validation.");
        if (modeDemonstration.isActif()) {
            c.put("demonstration", "Démonstration : aucun argent réel n'est déposé ni versé. Modèle de contrat à faire "
                    + "valider par un juriste au Niger avant l'ouverture à de vrais utilisateurs.");
        }
        String texte = ecrire(c);
        Contrat contrat = new Contrat();
        contrat.setNumero(numero);
        contrat.setType(type);
        contrat.setEscrowTransaction(t);
        contrat.setDevis(devis);
        contrat.setCgVersion(cg.getVersion());
        contrat.setContenu(texte);
        contrat.setEmpreinte(sha256(texte));
        contrat.setStatut(ContratStatus.A_SIGNER);
        Contrat saved = contratRepository.save(contrat);

        String lien = "/chantiers/" + t.getId();
        String msg = "Le contrat de " + p.getTitre() + " est prêt. Lisez-le et acceptez-le pour lancer le chantier.";
        notificationService.notifier(client, "Contrat à signer", msg, lien);
        notificationService.notifier(prestataire, "Contrat à signer", msg, lien);
        return saved;
    }

    private Map<String, Object> partie(User u, String role) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("role", role);
        m.put("nom", Fiches.nom(u));
        m.put("profil", u.getProfileType() != null ? u.getProfileType().name() : null);
        m.put("telephone", u.getPhone());
        m.put("verification", niveau(u));
        Object c = Hibernate.unproxy(u);
        if (c instanceof EntrepriseBTP e) {
            m.put("rccm", e.getRccm());
            m.put("nif", e.getNif());
        }
        return m;
    }

    /** Niveau de verification en mots simples, a la date de generation (clauses communes). */
    static String niveau(User u) {
        List<String> b = Fiches.badges(u);
        if (b.contains(Fiches.PROFESSIONNEL_VERIFIE)) {
            return "Documents professionnels vérifiés";
        }
        if (b.contains(Fiches.IDENTITE_VERIFIEE)) {
            return "Pièce d'identité vérifiée";
        }
        if (b.contains(Fiches.TELEPHONE_VERIFIE)) {
            return "Téléphone vérifié";
        }
        return "Non vérifié";
    }

    private List<Map<String, String>> clauses(boolean simplifie, boolean avance) {
        List<Map<String, String>> l = new ArrayList<>();
        l.add(clause("Étapes et dépôt", "Chaque étape a sa description, son montant, son délai et sa preuve attendue. "
                + "Aucune étape ne commence avant le dépôt de son argent ; le prestataire est prévenu dès le dépôt."));
        if (avance) {
            l.add(clause("Avance de démarrage", "Le prestataire prouve l'installation du chantier dans les "
                    + delaiDemarrageJours + " jours qui suivent le versement de l'avance. Sans preuve : rappel, gel des étapes, "
                    + "médiation et remboursement de la part non employée."));
        }
        l.add(clause("Validation d'une étape", "Le client valide l'étape ou demande une correction motivée. Sans réponse dans les "
                + heuresValidation + " heures qui suivent l'envoi de la preuve, l'étape est validée automatiquement. "
                + "Chaque décision donne lieu à un procès-verbal."));
        l.add(clause("Modification", "Aucune modification de prix, d'étape ou de délai sans avenant accepté par les deux parties. "
                + "Une étape ajoutée est financée avant d'être exécutée."));
        l.add(clause("Réception", "À la fin des travaux, le client établit le procès-verbal de réception, avec ou sans réserves. "
                + "Les réserves sont levées dans le délai indiqué au procès-verbal."));
        l.add(clause("Réclamation et médiation", "Une réclamation ne suspend que le versement de l'étape contestée ; le reste du "
                + "chantier continue. Gida Jari instruit la réclamation et rend une décision écrite sous " + delaiMediationHeures
                + " heures, sans préjudice d'un recours devant les juridictions compétentes."));
        if (!simplifie) {
            l.add(clause("Résiliation", "En cas de résiliation, les étapes payées restent acquises ; l'argent déposé et non versé "
                    + "est rendu au client après décision de médiation."));
            l.add(clause("Matériaux", "Les matériaux sont fournis comme indiqué dans « Compris » et « Non compris », conformes "
                    + "aux quantités et qualités prévues."));
        }
        l.add(clause("Rôle de Gida Jari", "Gida Jari n'est pas partie au présent contrat : elle fournit le modèle, conserve les "
                + "preuves et organise la médiation."));
        return l;
    }

    private static Map<String, String> clause(String titre, String texte) {
        Map<String, String> m = new LinkedHashMap<>();
        m.put("titre", titre);
        m.put("texte", texte);
        return m;
    }

    /** Une partie accepte le contrat ; a la seconde acceptation, il est signe. */
    @Transactional
    public ContratVue accepterContrat(String contratId, User u) {
        Contrat c = getContrat(contratId);
        EscrowTransaction t = c.getEscrowTransaction();
        String role = role(t, u);
        if (c.getStatut() != ContratStatus.A_SIGNER) {
            throw new IllegalStateException("Ce contrat n'attend plus d'acceptation");
        }
        if ("INGENIEUR_SUIVI".equals(role)) {
            throw new AccesRefuseException("Seuls le client et le prestataire acceptent le contrat");
        }
        if (!aAccepteCourantes(u)) {
            throw new IllegalStateException("Acceptez d'abord les conditions générales en vigueur");
        }
        Instant now = Instant.now();
        User autre;
        if ("CLIENT".equals(role)) {
            if (c.getAccepteClientLe() == null) {
                c.setAccepteClientLe(now);
            }
            autre = t.getBeneficiaire();
        } else {
            if (c.getAcceptePrestataireLe() == null) {
                c.setAcceptePrestataireLe(now);
            }
            autre = t.getPayeur();
        }
        String lien = "/chantiers/" + t.getId();
        if (c.getAccepteClientLe() != null && c.getAcceptePrestataireLe() != null) {
            c.setStatut(ContratStatus.SIGNE);
            c.setSigneLe(now);
            notificationService.notifier(t.getPayeur(), "Contrat signé",
                    "Le contrat de " + t.getProjet().getTitre() + " est accepté par les deux parties. Vous pouvez déposer "
                            + (t.avanceFcfa() > 0 ? "l'avance et l'argent de l'étape 1." : "l'argent de l'étape 1."), lien);
            notificationService.notifier(t.getBeneficiaire(), "Contrat signé",
                    "Le contrat de " + t.getProjet().getTitre() + " est accepté par les deux parties. Attendez le message "
                            + "« Argent déposé » avant de commencer.", lien);
        } else {
            notificationService.notifier(autre, "Contrat à signer",
                    Fiches.nom(u) + " a accepté le contrat de " + t.getProjet().getTitre() + ". À vous de le lire et de l'accepter.", lien);
        }
        contratRepository.save(c);
        return vueContrat(c, u);
    }

    @Transactional(readOnly = true)
    public ContratVue contrat(String contratId, User u) {
        Contrat c = getContrat(contratId);
        role(c.getEscrowTransaction(), u);
        return vueContrat(c, u);
    }

    /** Lecture par l'administration (journalisee par l'appelant). */
    @Transactional(readOnly = true)
    public ContratVue contratAdmin(String contratId, User admin) {
        Contrat c = getContrat(contratId);
        return new ContratVue(resume(c, admin, "ADMIN"), lire(c.getContenu()), c.getEmpreinte(),
                avenantRepository.findByContratIdOrderByNumeroAsc(c.getId()).stream().map(a -> vue(a, admin)).toList(), "ADMIN");
    }

    private ContratVue vueContrat(Contrat c, User u) {
        String role = role(c.getEscrowTransaction(), u);
        return new ContratVue(resume(c, u, role), lire(c.getContenu()), c.getEmpreinte(),
                avenantRepository.findByContratIdOrderByNumeroAsc(c.getId()).stream().map(a -> vue(a, u)).toList(), role);
    }

    private ContratResume resume(Contrat c, User u, String role) {
        boolean jAi = ("CLIENT".equals(role) && c.getAccepteClientLe() != null)
                || ("PRESTATAIRE".equals(role) && c.getAcceptePrestataireLe() != null);
        boolean peux = c.getStatut() == ContratStatus.A_SIGNER && !jAi
                && ("CLIENT".equals(role) || "PRESTATAIRE".equals(role));
        String titre = "CT-02".equals(c.getType()) ? "Contrat de travaux simplifié" : "Contrat de travaux par étapes";
        return new ContratResume(c.getId(), c.getNumero(), c.getType(), titre, c.getStatut().name(),
                c.getAccepteClientLe(), c.getAcceptePrestataireLe(), c.getSigneLe(), jAi, peux, c.getCgVersion(), c.getCreatedAt());
    }

    // ================================================================== Avenant (DC-03)

    @Transactional
    public AvenantVue proposerAvenant(String contratId, User u, AvenantType type, String motif, String jalonId,
                                      String libelle, Long montantFcfa, Integer dureeJours, String nouveauDelai) {
        Contrat c = getContrat(contratId);
        EscrowTransaction t = c.getEscrowTransaction();
        String role = role(t, u);
        if ("INGENIEUR_SUIVI".equals(role)) {
            throw new AccesRefuseException("Seuls le client et le prestataire proposent un avenant");
        }
        exigerAvenantPossible(c, t);
        if (avenantRepository.findByContratIdOrderByNumeroAsc(c.getId()).stream().anyMatch(a -> a.getStatut() == AvenantStatus.PROPOSE)) {
            throw new IllegalStateException("Un avenant attend déjà une réponse : attendez-la ou retirez-le");
        }
        if (motif == null || motif.isBlank()) {
            throw new IllegalArgumentException("Expliquez la raison de l'avenant");
        }
        Avenant a = new Avenant();
        a.setContrat(c);
        a.setType(type);
        a.setProposePar(u);
        a.setMotif(motif.trim());
        switch (type) {
            case AJOUT_ETAPE -> {
                if (libelle == null || libelle.isBlank() || montantFcfa == null || montantFcfa <= 0) {
                    throw new IllegalArgumentException("Indiquez le libellé et le montant de la nouvelle étape");
                }
                a.setLibelle(libelle.trim());
                a.setMontantFcfa(montantFcfa);
                a.setDureeJours(dureeJours);
            }
            case MODIF_ETAPE -> {
                Jalon j = jalonRepository.findById(jalonId == null ? "" : jalonId)
                        .orElseThrow(() -> new IllegalArgumentException("Choisissez l'étape à modifier"));
                EscrowMilestone m = tranche(t, j);
                exigerEtapeModifiable(m);
                if ((libelle == null || libelle.isBlank()) && montantFcfa == null && dureeJours == null) {
                    throw new IllegalArgumentException("Indiquez ce qui change dans l'étape");
                }
                if (montantFcfa != null && montantFcfa < m.getAvanceRembourseeFcfa() + 1) {
                    throw new IllegalArgumentException("Le montant doit rester supérieur à la part d'avance remboursée sur cette étape ("
                            + DevisService.fcfa(m.getAvanceRembourseeFcfa()) + " FCFA)");
                }
                a.setJalon(j);
                a.setLibelle(libelle != null && !libelle.isBlank() ? libelle.trim() : null);
                a.setMontantFcfa(montantFcfa);
                a.setDureeJours(dureeJours);
            }
            case DELAI -> {
                if (nouveauDelai == null || nouveauDelai.isBlank()) {
                    throw new IllegalArgumentException("Indiquez le nouveau délai");
                }
                a.setNouveauDelai(nouveauDelai.trim());
            }
        }
        a.setNumero(avenantRepository.findByContratIdOrderByNumeroAsc(c.getId()).size() + 1);
        Avenant saved = avenantRepository.save(a);
        User autre = "CLIENT".equals(role) ? t.getBeneficiaire() : t.getPayeur();
        notificationService.notifier(autre, "Avenant à examiner",
                Fiches.nom(u) + " propose une modification de " + t.getProjet().getTitre() + ".", "/chantiers/" + t.getId());
        return vue(saved, u);
    }

    @Transactional
    public AvenantVue accepterAvenant(String avenantId, User u) {
        Avenant a = getAvenant(avenantId);
        Contrat c = a.getContrat();
        EscrowTransaction t = c.getEscrowTransaction();
        exigerDecideur(a, t, u);
        exigerAvenantPossible(c, t);
        Map<String, Object> contenu = new LinkedHashMap<>();
        contenu.put("type", a.getType().name());
        contenu.put("motif", a.getMotif());
        contenu.put("totalAvantFcfa", t.getMontantTotalFcfa());
        switch (a.getType()) {
            case AJOUT_ETAPE -> {
                int ordre = t.getMilestones().stream().filter(m -> m.getJalon() != null)
                        .mapToInt(m -> m.getJalon().getOrdre()).max().orElse(0) + 1;
                Jalon j = new Jalon();
                j.setProjet(t.getProjet());
                j.setOrdre(ordre);
                j.setLibelle(a.getLibelle());
                j.setMontantFcfa(a.getMontantFcfa());
                j.setDureeJours(a.getDureeJours());
                t.getProjet().getJalons().add(j);
                jalonRepository.save(j);
                EscrowMilestone m = new EscrowMilestone();
                m.setEscrowTransaction(t);
                m.setJalon(j);
                m.setMontantFcfa(a.getMontantFcfa());
                t.getMilestones().add(m);
                t.setMontantTotalFcfa(t.getMontantTotalFcfa() + a.getMontantFcfa());
                a.setNouveauJalon(j);
                contenu.put("nouvelleEtape", Map.of("numero", ordre, "libelle", a.getLibelle(), "montantFcfa", a.getMontantFcfa()));
            }
            case MODIF_ETAPE -> {
                Jalon j = a.getJalon();
                EscrowMilestone m = tranche(t, j);
                exigerEtapeModifiable(m);
                Map<String, Object> avant = new LinkedHashMap<>();
                avant.put("libelle", j.getLibelle());
                avant.put("montantFcfa", m.getMontantFcfa());
                avant.put("dureeJours", j.getDureeJours());
                contenu.put("avant", avant);
                if (a.getLibelle() != null) {
                    j.setLibelle(a.getLibelle());
                }
                if (a.getDureeJours() != null) {
                    j.setDureeJours(a.getDureeJours());
                }
                if (a.getMontantFcfa() != null) {
                    t.setMontantTotalFcfa(t.getMontantTotalFcfa() - m.getMontantFcfa() + a.getMontantFcfa());
                    m.setMontantFcfa(a.getMontantFcfa());
                    j.setMontantFcfa(a.getMontantFcfa());
                }
                jalonRepository.save(j);
                Map<String, Object> apres = new LinkedHashMap<>();
                apres.put("libelle", j.getLibelle());
                apres.put("montantFcfa", m.getMontantFcfa());
                apres.put("dureeJours", j.getDureeJours());
                contenu.put("apres", apres);
                contenu.put("etapeNumero", j.getOrdre());
            }
            case DELAI -> {
                contenu.put("delaiAvant", t.getDelai());
                t.setDelai(a.getNouveauDelai());
                contenu.put("delaiApres", a.getNouveauDelai());
            }
        }
        contenu.put("totalApresFcfa", t.getMontantTotalFcfa());
        t.setUpdatedAt(Instant.now());
        escrowTransactionRepository.save(t);
        a.setStatut(AvenantStatus.ACCEPTE);
        a.setDecidePar(u);
        a.setDecideLe(Instant.now());
        a.setContenu(ecrire(contenu));
        avenantRepository.save(a);
        String suite = a.getType() == AvenantType.AJOUT_ETAPE ? " La nouvelle étape sera financée avant d'être exécutée." : "";
        notificationService.notifier(a.getProposePar(), "Avenant accepté",
                Fiches.nom(u) + " a accepté l'avenant n° " + a.getNumero() + " de " + t.getProjet().getTitre() + "." + suite,
                "/chantiers/" + t.getId());
        return vue(a, u);
    }

    @Transactional
    public AvenantVue refuserAvenant(String avenantId, User u, String motif) {
        Avenant a = getAvenant(avenantId);
        EscrowTransaction t = a.getContrat().getEscrowTransaction();
        exigerDecideur(a, t, u);
        a.setStatut(AvenantStatus.REFUSE);
        a.setDecidePar(u);
        a.setDecideLe(Instant.now());
        a.setMotifRefus(motif == null || motif.isBlank() ? null : motif.trim());
        avenantRepository.save(a);
        notificationService.notifier(a.getProposePar(), "Avenant refusé",
                Fiches.nom(u) + " n'a pas accepté l'avenant n° " + a.getNumero() + " de " + t.getProjet().getTitre()
                        + ". Le contrat reste inchangé.", "/chantiers/" + t.getId());
        return vue(a, u);
    }

    @Transactional
    public AvenantVue retirerAvenant(String avenantId, User u) {
        Avenant a = getAvenant(avenantId);
        if (!a.getProposePar().getId().equals(u.getId())) {
            throw new AccesRefuseException("Seul l'auteur de l'avenant peut le retirer");
        }
        if (a.getStatut() != AvenantStatus.PROPOSE) {
            throw new IllegalStateException("Cet avenant a déjà reçu une réponse");
        }
        a.setStatut(AvenantStatus.RETIRE);
        avenantRepository.save(a);
        return vue(a, u);
    }

    private void exigerDecideur(Avenant a, EscrowTransaction t, User u) {
        String role = role(t, u);
        if ("INGENIEUR_SUIVI".equals(role)) {
            throw new AccesRefuseException("Seuls le client et le prestataire décident d'un avenant");
        }
        if (a.getProposePar().getId().equals(u.getId())) {
            throw new AccesRefuseException("C'est l'autre partie qui accepte ou refuse votre avenant");
        }
        if (a.getStatut() != AvenantStatus.PROPOSE) {
            throw new IllegalStateException("Cet avenant a déjà reçu une réponse");
        }
    }

    private static void exigerAvenantPossible(Contrat c, EscrowTransaction t) {
        if (c.getStatut() != ContratStatus.SIGNE) {
            throw new IllegalStateException("Un avenant ne se propose qu'après la signature du contrat");
        }
        if (TERMINES.contains(t.getStatut()) || t.getReceptionneLe() != null) {
            throw new IllegalStateException("Le chantier est terminé : plus d'avenant possible");
        }
    }

    private static void exigerEtapeModifiable(EscrowMilestone m) {
        if (m.isAvance() || m.isDepose() || m.getJalon().getStatut() != JalonStatus.A_FAIRE) {
            throw new IllegalStateException("Seule une étape dont l'argent n'est pas encore déposé peut être modifiée");
        }
    }

    private static EscrowMilestone tranche(EscrowTransaction t, Jalon j) {
        return t.getMilestones().stream().filter(m -> m.getJalon() != null && m.getJalon().getId().equals(j.getId()))
                .findFirst().orElseThrow(() -> new IllegalArgumentException("Cette étape n'appartient pas au chantier"));
    }

    private AvenantVue vue(Avenant a, User u) {
        EscrowTransaction t = a.getContrat().getEscrowTransaction();
        boolean moi = a.getProposePar().getId().equals(u.getId());
        boolean partie = t.getPayeur().getId().equals(u.getId()) || t.getBeneficiaire().getId().equals(u.getId());
        Jalon j = a.getJalon() != null ? a.getJalon() : a.getNouveauJalon();
        Map<String, Object> contenu = a.getContenu() != null ? lire(a.getContenu()) : Map.of();
        @SuppressWarnings("unchecked")
        Map<String, Object> avant = (Map<String, Object>) contenu.getOrDefault("avant", Map.of());
        String libelleAvant = a.getType() == AvenantType.MODIF_ETAPE
                ? (String) avant.getOrDefault("libelle", a.getJalon() != null ? a.getJalon().getLibelle() : null) : null;
        Long montantAvant = null;
        if (a.getType() == AvenantType.MODIF_ETAPE) {
            Object v = avant.get("montantFcfa");
            montantAvant = v instanceof Number n ? n.longValue()
                    : t.getMilestones().stream().filter(m -> m.getJalon() != null && a.getJalon() != null
                    && m.getJalon().getId().equals(a.getJalon().getId())).map(EscrowMilestone::getMontantFcfa).findFirst().orElse(null);
        }
        String delaiAvant = a.getType() == AvenantType.DELAI
                ? (String) contenu.getOrDefault("delaiAvant", t.getDelai()) : null;
        return new AvenantVue(a.getId(), a.getNumero(), a.getType().name(), a.getStatut().name(), a.getMotif(),
                Fiches.Personne.de(a.getProposePar()), moi, partie && !moi && a.getStatut() == AvenantStatus.PROPOSE,
                j != null ? j.getId() : null, j != null ? j.getOrdre() : null, libelleAvant, montantAvant,
                a.getLibelle(), a.getMontantFcfa(), a.getDureeJours(), delaiAvant, a.getNouveauDelai(), a.getMotifRefus(),
                a.getCreatedAt(), a.getDecideLe());
    }

    // ================================================================== Proces-verbaux (DC-04)

    /** CT-10 : un proces-verbal a chaque validation ou demande de correction d'etape. */
    @EventListener
    @Transactional
    public void surEtapeDecidee(EscrowService.EtapeDecidee e) {
        EscrowTransaction t = escrowTransactionRepository.findById(e.chantierId()).orElse(null);
        Jalon j = jalonRepository.findById(e.jalonId()).orElse(null);
        if (t == null || j == null) {
            return;
        }
        User auteur = e.auteurId() != null ? userRepository.findById(e.auteurId()).orElse(null) : null;
        Map<String, Object> c = baseChantier(t);
        Map<String, Object> etape = new LinkedHashMap<>();
        etape.put("numero", j.getOrdre());
        etape.put("libelle", j.getLibelle());
        etape.put("montantFcfa", j.getMontantFcfa());
        etape.put("photos", j.getPreuvePhotoUrls() == null ? List.of()
                : Arrays.stream(j.getPreuvePhotoUrls().split(",")).map(String::trim).filter(s -> !s.isEmpty()).toList());
        etape.put("positionFournie", j.positionFournie());
        etape.put("latitude", j.getLatitude());
        etape.put("longitude", j.getLongitude());
        etape.put("preuveEnvoyeeLe", j.getSoumisLe() != null ? j.getSoumisLe().toString() : null);
        c.put("etape", etape);
        c.put("decision", e.validee() ? "Étape validée" : "Correction demandée");
        c.put("motif", e.motif());
        c.put("decidePar", auteur != null ? Fiches.nom(auteur)
                : "Validation automatique : pas de réponse du client dans les " + heuresValidation + " heures");
        c.put("ingenieurSuivi", t.getIngenieurSuivi() != null ? Fiches.nom(t.getIngenieurSuivi()) : null);

        ProcesVerbal pv = new ProcesVerbal();
        pv.setNumero(numeroPv());
        pv.setType(ProcesVerbalType.CONSTAT_ETAPE);
        pv.setEscrowTransaction(t);
        pv.setJalon(j);
        pv.setDecision(e.validee() ? "VALIDEE" : "CORRECTION_DEMANDEE");
        pv.setMotif(e.motif());
        pv.setAuteur(auteur);
        pv.setAutomatique(e.automatique());
        c.put("numero", pv.getNumero());
        pv.setContenu(ecrire(c));
        pvRepository.save(pv);
    }

    /** CT-11 : reception des travaux par le client, avec ou sans reserves. */
    @Transactional
    public ProcesVerbalVue receptionner(String chantierId, User client, List<String> reserves, Integer delaiLeveeJours) {
        EscrowTransaction t = getChantier(chantierId);
        if (!t.getPayeur().getId().equals(client.getId())) {
            throw new AccesRefuseException("Seul le client réceptionne les travaux");
        }
        if (!receptionPossible(t)) {
            throw new IllegalStateException("La réception se fait quand toutes les étapes sont validées");
        }
        List<String> liste = reserves == null ? List.of()
                : reserves.stream().filter(r -> r != null && !r.isBlank()).map(String::trim).toList();
        if (!liste.isEmpty() && (delaiLeveeJours == null || delaiLeveeJours < 1)) {
            throw new IllegalArgumentException("Indiquez le délai pour lever les réserves (en jours)");
        }
        Map<String, Object> c = baseChantier(t);
        c.put("decision", liste.isEmpty() ? "Réception sans réserves" : "Réception avec réserves");
        c.put("reserves", liste);
        c.put("delaiLeveeJours", liste.isEmpty() ? null : delaiLeveeJours);
        c.put("etapes", t.getMilestones().stream().filter(m -> !m.isAvance() && m.getJalon() != null)
                .sorted(Comparator.comparing(m -> m.getJalon().getOrdre()))
                .map(m -> Map.of("numero", m.getJalon().getOrdre(), "libelle", m.getJalon().getLibelle(),
                        "montantFcfa", m.getMontantFcfa(), "statut", m.getJalon().getStatut().name()))
                .toList());
        c.put("garantie", "La période de garantie commence à la date de ce procès-verbal"
                + (liste.isEmpty() ? "." : ", une fois les réserves levées."));
        c.put("decidePar", Fiches.nom(client));
        ProcesVerbal pv = new ProcesVerbal();
        pv.setNumero(numeroPv());
        pv.setType(ProcesVerbalType.RECEPTION);
        pv.setEscrowTransaction(t);
        pv.setDecision(liste.isEmpty() ? "SANS_RESERVES" : "AVEC_RESERVES");
        pv.setReserves(liste.isEmpty() ? null : String.join("\n", liste));
        pv.setDelaiLeveeJours(liste.isEmpty() ? null : delaiLeveeJours);
        pv.setAuteur(client);
        c.put("numero", pv.getNumero());
        pv.setContenu(ecrire(c));
        pvRepository.save(pv);
        t.setReceptionneLe(Instant.now());
        escrowTransactionRepository.save(t);
        String texte = liste.isEmpty()
                ? Fiches.nom(client) + " a réceptionné les travaux de " + t.getProjet().getTitre() + " sans réserves."
                : Fiches.nom(client) + " a réceptionné les travaux de " + t.getProjet().getTitre() + " avec " + liste.size()
                + " réserve(s) à lever sous " + delaiLeveeJours + " jours.";
        notificationService.notifier(t.getBeneficiaire(), "Réception des travaux", texte, "/chantiers/" + t.getId());
        return vue(pv, client);
    }

    /** Le client constate que les reserves sont levees. */
    @Transactional
    public ProcesVerbalVue leverReserves(String pvId, User client) {
        ProcesVerbal pv = pvRepository.findById(pvId).orElseThrow(() -> new RessourceIntrouvableException("Procès-verbal introuvable"));
        EscrowTransaction t = pv.getEscrowTransaction();
        if (!t.getPayeur().getId().equals(client.getId())) {
            throw new AccesRefuseException("Seul le client lève les réserves");
        }
        if (pv.getType() != ProcesVerbalType.RECEPTION || pv.getReserves() == null || pv.getReservesLeveesLe() != null) {
            throw new IllegalStateException("Aucune réserve à lever sur ce procès-verbal");
        }
        pv.setReservesLeveesLe(Instant.now());
        pvRepository.save(pv);
        notificationService.notifier(t.getBeneficiaire(), "Réserves levées",
                Fiches.nom(client) + " confirme que les réserves de " + t.getProjet().getTitre() + " sont levées.",
                "/chantiers/" + t.getId());
        return vue(pv, client);
    }

    @Transactional(readOnly = true)
    public ProcesVerbalVue procesVerbal(String pvId, User u) {
        ProcesVerbal pv = pvRepository.findById(pvId).orElseThrow(() -> new RessourceIntrouvableException("Procès-verbal introuvable"));
        role(pv.getEscrowTransaction(), u);
        return vue(pv, u);
    }

    private boolean receptionPossible(EscrowTransaction t) {
        if (t.getReceptionneLe() != null || t.getStatut() == EscrowStatus.REFUNDED || t.getStatut() == EscrowStatus.RESOLVED_CLIENT) {
            return false;
        }
        List<EscrowMilestone> etapes = t.getMilestones().stream().filter(m -> !m.isAvance() && m.getJalon() != null).toList();
        return !etapes.isEmpty() && etapes.stream().allMatch(m -> m.getJalon().getStatut() == JalonStatus.VALIDE
                || m.getJalon().getStatut() == JalonStatus.ANNULE)
                && etapes.stream().anyMatch(m -> m.getJalon().getStatut() == JalonStatus.VALIDE);
    }

    private ProcesVerbalVue vue(ProcesVerbal pv, User u) {
        boolean client = pv.getEscrowTransaction().getPayeur().getId().equals(u.getId());
        String titre = pv.getType() == ProcesVerbalType.RECEPTION ? "Procès-verbal de réception"
                : "Procès-verbal de constat — étape " + (pv.getJalon() != null ? pv.getJalon().getOrdre() : "");
        List<String> reserves = pv.getReserves() == null ? List.of() : List.of(pv.getReserves().split("\n"));
        return new ProcesVerbalVue(pv.getId(), pv.getNumero(), pv.getType().name(), titre, pv.getDecision(), pv.getMotif(),
                reserves, pv.getDelaiLeveeJours(), pv.getReservesLeveesLe(), pv.isAutomatique(),
                pv.getJalon() != null ? pv.getJalon().getOrdre() : null, pv.getJalon() != null ? pv.getJalon().getLibelle() : null,
                pv.getCreatedAt(), lire(pv.getContenu()),
                client && !reserves.isEmpty() && pv.getReservesLeveesLe() == null);
    }

    private Map<String, Object> baseChantier(EscrowTransaction t) {
        Map<String, Object> c = new LinkedHashMap<>();
        c.put("chantier", t.getProjet().getTitre());
        c.put("lieu", t.getProjet().getLocalisation());
        c.put("client", Fiches.nom(t.getPayeur()));
        c.put("prestataire", Fiches.nom(t.getBeneficiaire()));
        contratRepository.findByEscrowTransactionId(t.getId()).ifPresent(k -> c.put("contrat", k.getNumero()));
        c.put("date", Instant.now().toString());
        c.put("dateTexte", DATE.format(Instant.now()));
        return c;
    }

    private String numeroPv() {
        return "GJ-PV-" + Year.now(ZoneId.of("Africa/Niamey")) + "-" + String.format("%06d", pvRepository.prochainNumero());
    }

    // ================================================================== Documents du chantier

    @Transactional(readOnly = true)
    public DocumentsChantier documents(String chantierId, User u) {
        EscrowTransaction t = getChantier(chantierId);
        String role = role(t, u);
        Optional<Contrat> c = contratRepository.findByEscrowTransactionId(t.getId());
        List<AvenantVue> avenants = c.map(k -> avenantRepository.findByContratIdOrderByNumeroAsc(k.getId()).stream()
                .map(a -> vue(a, u)).toList()).orElse(List.of());
        List<ProcesVerbalVue> pvs = pvRepository.findByEscrowTransactionIdOrderByCreatedAtAsc(t.getId()).stream()
                .map(p -> vue(p, u)).toList();
        boolean avenantPossible = c.isPresent() && c.get().getStatut() == ContratStatus.SIGNE
                && !TERMINES.contains(t.getStatut()) && t.getReceptionneLe() == null && !"INGENIEUR_SUIVI".equals(role)
                && avenants.stream().noneMatch(a -> "PROPOSE".equals(a.statut()));
        return new DocumentsChantier(c.map(k -> resume(k, u, role)).orElse(null), avenants, pvs,
                "CLIENT".equals(role) && receptionPossible(t), avenantPossible, role);
    }

    /** Statut du contrat d'un chantier pour l'ecran (null : chantier d'avant les contrats). */
    public Optional<Contrat> contratDuChantier(String chantierId) {
        return contratRepository.findByEscrowTransactionId(chantierId);
    }

    // ================================================================== Outils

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

    private Contrat getContrat(String id) {
        return contratRepository.findById(id).orElseThrow(() -> new RessourceIntrouvableException("Contrat introuvable"));
    }

    private Avenant getAvenant(String id) {
        return avenantRepository.findById(id).orElseThrow(() -> new RessourceIntrouvableException("Avenant introuvable"));
    }

    private EscrowTransaction getChantier(String id) {
        return escrowTransactionRepository.findById(id).orElseThrow(() -> new RessourceIntrouvableException("Chantier introuvable"));
    }

    private String ecrire(Object o) {
        try {
            return json.writeValueAsString(o);
        } catch (Exception e) {
            throw new IllegalStateException("Document illisible", e);
        }
    }

    private Map<String, Object> lire(String texte) {
        try {
            return json.readValue(texte, new TypeReference<LinkedHashMap<String, Object>>() {});
        } catch (Exception e) {
            return Map.of();
        }
    }

    static String sha256(String texte) {
        try {
            byte[] h = MessageDigest.getInstance("SHA-256").digest(texte.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(h);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
