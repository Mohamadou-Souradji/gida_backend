package com.gidajari.service;

import com.gidajari.dto.AdminGestion.*;
import com.gidajari.dto.AdminVues;
import com.gidajari.dto.AdminVues.Page;
import com.gidajari.dto.AdminVues.Personne;
import com.gidajari.dto.AdminVues.RetraitLigne;
import com.gidajari.dto.Fiches;
import com.gidajari.dto.Requetes.ProjetModificationRequest;
import com.gidajari.entity.*;
import com.gidajari.entity.enums.*;
import com.gidajari.repository.*;
import com.gidajari.service.exception.RessourceIntrouvableException;
import lombok.RequiredArgsConstructor;
import org.hibernate.Hibernate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.text.Normalizer;
import java.time.Instant;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Back-office complet : l'equipe voit QUI sont les utilisateurs et CE QU'ILS FONT, et a la main
 * sur les comptes (suspendre, corriger, verifier, mot de passe, message) et sur tout le contenu
 * (projets, devis, propositions, chantiers, avis, produits, appels d'offres, conversations).
 * Chaque action est motivee, journalisee et, quand elle touche quelqu'un, notifiee.
 */
@Service
@RequiredArgsConstructor
public class AdminGestionService {

    private static final Set<EscrowStatus> TERMINAUX = EnumSet.of(EscrowStatus.COMPLETED, EscrowStatus.RESOLVED_CLIENT,
            EscrowStatus.RESOLVED_PROVIDER, EscrowStatus.REFUNDED);
    private static final String ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnpqrstuvwxyz23456789";

    private final UserRepository userRepository;
    private final ProjetRepository projetRepository;
    private final DevisRepository devisRepository;
    private final PropositionEtudeRepository propositionRepository;
    private final EscrowTransactionRepository escrowRepository;
    private final ReclamationRepository reclamationRepository;
    private final KYCSubmissionRepository kycRepository;
    private final NotationRepository notationRepository;
    private final CatalogProduitRepository produitRepository;
    private final AppelOffreRepository appelOffreRepository;
    private final CandidatureAORepository candidatureRepository;
    private final RetraitCompteRepository retraitRepository;
    private final PortfolioItemRepository portfolioRepository;
    private final ConversationRepository conversationRepository;
    private final MessageRepository messageRepository;
    private final AdminActionLogRepository journalRepository;
    private final RefreshTokenRepository refreshTokenRepository;
    private final JalonRepository jalonRepository;
    private final AdminJournalService journal;
    private final AdminEquipeService equipe;
    private final NotificationService notificationService;
    private final NotationService notationService;
    private final ProjetService projetService;
    private final DevisService devisService;
    private final PasswordEncoder passwordEncoder;
    private final KYCService kycService;

    // ================================================================== utilisateurs

    /**
     * Liste des utilisateurs : recherche (nom, telephone, email, metier, zone), filtres profil,
     * verification, actif. Avec, pour chacun, ce qu'il fait : projets, devis, chantiers, solde, note.
     */
    @Transactional(readOnly = true)
    public Page<UtilisateurLigne> utilisateurs(String q, ProfileType profil, KycLevel niveau, Boolean actif,
                                               int page, int taille) {
        Compteurs c = compteurs();
        String nq = norm(q);
        String chiffres = q == null ? "" : q.replaceAll("[^0-9]", "");
        List<UtilisateurLigne> lignes = userRepository.findAll().stream()
                .filter(u -> profil == null || u.getProfileType() == profil)
                .filter(u -> niveau == null || u.getKycLevel() == niveau)
                .filter(u -> actif == null || u.isActif() == actif)
                .map(u -> ligne(u, c))
                .filter(l -> nq.isEmpty()
                        || norm(l.nom()).contains(nq) || norm(l.email()).contains(nq)
                        || norm(l.metier()).contains(nq) || norm(l.zone()).contains(nq)
                        || (chiffres.length() >= 4 && l.phone() != null && l.phone().contains(chiffres)))
                .sorted(Comparator.comparing(UtilisateurLigne::inscritLe, Comparator.nullsLast(Comparator.reverseOrder())))
                .toList();
        return paginer(lignes, page, taille);
    }

    /** Fiche complete : identite, profil detaille, argent, et toute son activite. */
    @Transactional(readOnly = true)
    public UtilisateurFiche fiche(String id) {
        User u = getUser(id);
        Compteurs c = compteurs();
        UtilisateurLigne resume = ligne(u, c);

        List<ProjetResume> projets = projetRepository.findByClientIdOrderByCreatedAtDesc(id).stream()
                .map(this::projetResume).toList();

        List<Devis> devisListe = new ArrayList<>(devisRepository.findByPrestataireIdOrderByCreatedAtDesc(id));
        projetRepository.findByClientIdOrderByCreatedAtDesc(id)
                .forEach(p -> devisListe.addAll(devisRepository.findByProjetIdOrderByCreatedAtDesc(p.getId())));
        List<DevisResume> devis = devisListe.stream().distinct()
                .sorted(Comparator.comparing(Devis::getCreatedAt).reversed()).map(this::devisResume).toList();

        List<PropositionEtude> props = new ArrayList<>(propositionRepository.findByExpertIdOrderByCreatedAtDesc(id));
        props.addAll(propositionRepository.findByProjet_Client_IdOrderByCreatedAtDesc(id));
        List<PropositionResume> propositions = props.stream().distinct().map(this::propositionResume).toList();

        List<EscrowTransaction> chantiersListe = escrowRepository.chantiersDe(id);
        List<ChantierResume> chantiers = chantiersListe.stream().map(t -> chantierResume(t, id)).toList();
        List<ReclamationResume> reclamations = chantiersListe.stream()
                .flatMap(t -> reclamationRepository.findByEscrowTransactionIdOrderByCreatedAtDesc(t.getId()).stream())
                .map(this::reclamationResume).toList();

        List<AvisLigne> recus = notationRepository.findByNotePourIdOrderByCreatedAtDesc(id).stream().map(this::avis).toList();
        List<AvisLigne> donnes = notationRepository.findByNoteParIdOrderByCreatedAtDesc(id).stream().map(this::avis).toList();
        List<ProduitLigne> produits = produitRepository.findByFournisseurId(id).stream().map(this::produit).toList();
        List<AppelOffreLigne> appels = appelOffreRepository.findByInstitutionIdOrderByCreatedAtDesc(id).stream()
                .map(this::appelOffre).toList();

        List<RetraitCompte> retraitsListe = retraitRepository.findAll().stream()
                .filter(r -> r.getUser().getId().equals(id))
                .sorted(Comparator.comparing(RetraitCompte::getCreatedAt).reversed()).toList();
        List<RetraitLigne> retraits = retraitsListe.stream()
                .map(r -> new RetraitLigne(r.getId(), Personne.de(r.getUser()), r.getOperateur().name(), r.getNumero(),
                        r.getMontantFcfa(), r.getReference(), r.getCreatedAt())).toList();

        long retire = retraitsListe.stream().mapToLong(RetraitCompte::getMontantFcfa).sum();
        long recu = chantiersListe.stream().filter(t -> t.getBeneficiaire().getId().equals(id))
                .flatMap(t -> t.getMilestones().stream()).filter(EscrowMilestone::isLibere)
                .mapToLong(m -> m.getMontantNetFcfa() == null ? 0 : m.getMontantNetFcfa()).sum();
        long paye = chantiersListe.stream().filter(t -> t.getPayeur().getId().equals(id))
                .mapToLong(EscrowTransaction::montantDeposeFcfa).sum();

        List<ConversationResume> conversations = conversationRepository.findByParticipant(id).stream().map(cv -> {
            List<Message> msgs = messageRepository.findByConversationIdOrderByCreatedAtAsc(cv.getId());
            return new ConversationResume(cv.getId(), cv.titreDuProjet(), Personne.de(cv.autre(id)), msgs.size(),
                    msgs.isEmpty() ? null : msgs.get(msgs.size() - 1).getCreatedAt());
        }).toList();

        java.util.List<String> cibles = new java.util.ArrayList<>(java.util.List.of(id));
        kycRepository.findByUserIdOrderByCreatedAtDesc(id).forEach(k -> cibles.add(k.getId()));
        List<JournalLigne> historique = journalRepository.findTop50ByCibleIdInOrderByCreatedAtDesc(cibles).stream()
                .map(j -> new JournalLigne(j.getAction(), j.getDetail(), AdminVues.nom(j.getAdmin()), j.getCreatedAt()))
                .toList();

        return new UtilisateurFiche(resume, profil(u), u.getMotifSuspension(), u.getSuspenduLe(),
                new ArgentResume(u.getWalletBalance() == null ? 0 : u.getWalletBalance(), retire, recu, paye),
                projets, devis, propositions, chantiers, reclamations,
                kycRepository.findByUserIdOrderByCreatedAtDesc(id).stream().map(this::kyc).toList(),
                recus, donnes, produits, appels, retraits, portfolioRepository.findByProprietaireIdOrderByCreatedAtDesc(id),
                conversations, historique);
    }

    /** Suspendre (motif obligatoire, deconnexion immediate) ou reactiver un compte. */
    @Transactional
    public UtilisateurLigne changerStatut(String id, boolean actif, String motif, User admin) {
        User u = getUser(id);
        if (u.getId().equals(admin.getId())) {
            throw new IllegalArgumentException("Vous ne pouvez pas suspendre votre propre compte");
        }
        if (!actif) {
            if (motif == null || motif.isBlank()) {
                throw new IllegalArgumentException("Indiquez le motif de la suspension");
            }
            if (equipe.roleDeUtilisateur(id).isPresent()) {
                throw new IllegalStateException("Ce compte fait partie de l'équipe : retirez-le d'abord de l'équipe");
            }
            u.setActif(false);
            u.setMotifSuspension(motif.trim());
            u.setSuspenduLe(Instant.now());
            refreshTokenRepository.deleteByUser(u);
            journal.journaliser(admin, "COMPTE_SUSPENDU", "User", id, motif.trim());
        } else {
            u.setActif(true);
            u.setMotifSuspension(null);
            u.setSuspenduLe(null);
            journal.journaliser(admin, "COMPTE_REACTIVE", "User", id, motif);
            notificationService.notifier(u, "Compte réactivé", "Votre compte Gida Jari est de nouveau actif.", "/compte");
        }
        userRepository.save(u);
        return ligne(u, compteurs());
    }

    /** Corrige le profil (champs autorises selon le profil). */
    @Transactional
    public UtilisateurFiche modifierProfil(String id, Map<String, String> champs, User admin) {
        User u = getUser(id);
        Object c = Hibernate.unproxy(u);
        List<String> changes = new ArrayList<>();
        for (Map.Entry<String, String> e : champs.entrySet()) {
            String cle = e.getKey();
            String v = e.getValue() == null || e.getValue().isBlank() ? null : e.getValue().trim();
            if (v != null && v.length() > 300) {
                throw new IllegalArgumentException("Valeur trop longue pour " + cle);
            }
            boolean ok = appliquer(c, u, cle, v);
            if (!ok) {
                throw new IllegalArgumentException("Champ « " + cle + " » non modifiable pour ce profil");
            }
            changes.add(cle);
        }
        userRepository.save(u);
        journal.journaliser(admin, "PROFIL_CORRIGE", "User", id, String.join(", ", changes));
        return fiche(id);
    }

    /** Pose le niveau de verification (en plus de la file des documents), motif obligatoire. */
    @Transactional
    public UtilisateurLigne changerNiveau(String id, KycLevel niveau, String motif, User admin) {
        User u = getUser(id);
        if (u.getId().equals(admin.getId())) {
            throw new com.gidajari.service.exception.AccesRefuseException(
                    "Vous ne pouvez pas changer votre propre vérification : un autre membre de l'équipe doit le faire.");
        }
        KycLevel avant = u.getKycLevel();
        u.setKycLevel(niveau);
        userRepository.save(u);
        kycService.enregistrerDecisionEquipe(u, niveau, admin, motif);
        journal.journaliser(admin, "VERIFICATION_MODIFIEE", "User", id, avant + " -> " + niveau + " : " + motif);
        notificationService.notifier(u, "Vérification mise à jour",
                "L'équipe Gida Jari a mis à jour la vérification de votre compte.", "/compte");
        return ligne(u, compteurs());
    }

    /**
     * Mot de passe temporaire (affiche une seule fois a l'admin, qui le transmet a la personne).
     * Toutes les sessions de la personne sont fermees ; elle le change ensuite dans Mon compte.
     */
    @Transactional
    public MotDePasseTemporaire reinitialiserMotDePasse(String id, User admin) {
        User u = getUser(id);
        SecureRandom alea = new SecureRandom();
        StringBuilder mdp = new StringBuilder("Gj-");
        for (int i = 0; i < 10; i++) {
            mdp.append(ALPHABET.charAt(alea.nextInt(ALPHABET.length())));
        }
        u.setPasswordHash(passwordEncoder.encode(mdp.toString()));
        userRepository.save(u);
        refreshTokenRepository.deleteByUser(u);
        journal.journaliser(admin, "MOT_DE_PASSE_REINITIALISE", "User", id, null);
        return new MotDePasseTemporaire(id, mdp.toString(),
                "Transmettez ce mot de passe à la personne. Il ne sera plus affiché. Elle doit le changer dans Mon compte.");
    }

    @Transactional
    public void envoyerMessage(String id, String titre, String message, User admin) {
        User u = getUser(id);
        notificationService.notifier(u, titre, message, "/notifications");
        journal.journaliser(admin, "MESSAGE_EQUIPE", "User", id, titre + " : " + message);
    }

    // ================================================================== historique des verifications

    /**
     * Toutes les verifications (en attente, validees, refusees, decisions directes), filtrables par
     * statut, profil, membre de l'equipe qui a decide, et recherche (nom, numero, document).
     */
    @Transactional(readOnly = true)
    public KycHistorique historiqueKyc(String statut, ProfileType profil, String traitePar, String q, int page, int taille) {
        String nq = norm(q);
        String chiffres = q == null ? "" : q.replaceAll("[^0-9]", "");
        List<KYCSubmission> toutes = kycRepository.findAll().stream()
                .sorted(Comparator.comparing((KYCSubmission k) -> k.getTraiteLe() != null ? k.getTraiteLe() : k.getCreatedAt()).reversed())
                .toList();
        Map<String, Long> parStatut = new LinkedHashMap<>();
        for (String s : List.of(KYCService.EN_ATTENTE, KYCService.APPROUVE, KYCService.REJETE, KYCService.DECISION_EQUIPE)) {
            parStatut.put(s, toutes.stream().filter(k -> s.equals(k.getStatut())).count());
        }
        Map<String, long[]> compte = new LinkedHashMap<>();
        Map<String, User> membres = new LinkedHashMap<>();
        for (KYCSubmission k : toutes) {
            if (k.getValideParAdmin() == null) {
                continue;
            }
            String aid = k.getValideParAdmin().getId();
            membres.putIfAbsent(aid, k.getValideParAdmin());
            long[] c = compte.computeIfAbsent(aid, x -> new long[3]);
            if (KYCService.APPROUVE.equals(k.getStatut())) c[0]++;
            else if (KYCService.REJETE.equals(k.getStatut())) c[1]++;
            else if (KYCService.DECISION_EQUIPE.equals(k.getStatut())) c[2]++;
        }
        List<DecisionsMembre> parMembre = compte.entrySet().stream()
                .map(e -> new DecisionsMembre(Personne.de(membres.get(e.getKey())),
                        equipe.roleDeUtilisateur(e.getKey()).map(Enum::name).orElse("ANCIEN_MEMBRE"),
                        e.getValue()[0], e.getValue()[1], e.getValue()[2]))
                .sorted(Comparator.comparingLong((DecisionsMembre m) -> m.approuves() + m.refuses() + m.decisionsDirectes()).reversed())
                .toList();
        List<KycLigne> lignes = toutes.stream()
                .filter(k -> statut == null || statut.isBlank() || statut.equals(k.getStatut()))
                .filter(k -> profil == null || k.getUser().getProfileType() == profil)
                .filter(k -> traitePar == null || traitePar.isBlank()
                        || (k.getValideParAdmin() != null && k.getValideParAdmin().getId().equals(traitePar)))
                .map(this::kyc)
                .filter(l -> nq.isEmpty() || norm(l.utilisateur().nom()).contains(nq) || norm(l.typeDocument()).contains(nq)
                        || (l.traitePar() != null && norm(l.traitePar().nom()).contains(nq))
                        || (chiffres.length() >= 4 && l.utilisateur().phone() != null && l.utilisateur().phone().contains(chiffres)))
                .toList();
        return new KycHistorique(paginer(lignes, page, taille), parStatut, parMembre);
    }

    private KycLigne kyc(KYCSubmission k) {
        User u = k.getUser();
        User a = k.getValideParAdmin();
        return new KycLigne(k.getId(), Personne.de(u), u.getProfileType() != null ? u.getProfileType().name() : null,
                k.getNiveauVise() != null ? k.getNiveauVise().name() : null, k.getTypeDocument(), k.getDocumentUrl(),
                k.getStatut(), k.getCommentaireValidation(), k.getCreatedAt(), k.getTraiteLe(),
                a == null ? null : Personne.de(a),
                a == null ? null : equipe.roleDeUtilisateur(a.getId()).map(Enum::name).orElse("ANCIEN_MEMBRE"));
    }

    // ================================================================== projets

    @Transactional
    public Projet modifierProjet(String id, ProjetModificationRequest req, User admin) {
        Projet p = getProjet(id);
        Projet modifie = projetService.modifier(id, p.getClient(), req);
        journal.journaliser(admin, "PROJET_CORRIGE", "Projet", id, null);
        notificationService.notifier(p.getClient(), "Projet corrigé",
                "L'équipe Gida Jari a corrigé votre projet " + p.getTitre() + ".", "/projets/" + id);
        return modifie;
    }

    /** Retire un projet (contenu inapproprie, doublon...) tant qu'il n'a pas de chantier. */
    @Transactional
    public Projet retirerProjet(String id, String motif, User admin) {
        Projet p = getProjet(id);
        boolean chantierEnCours = escrowRepository.findByProjetIdOrderByCreatedAtDesc(id).stream()
                .anyMatch(t -> !TERMINAUX.contains(t.getStatut()));
        if (chantierEnCours) {
            throw new IllegalStateException("Ce projet a un chantier en cours : annulez d'abord le chantier");
        }
        if (p.getStatut() == ProjetStatus.RETIRE) {
            return p;
        }
        p.setStatut(ProjetStatus.RETIRE);
        p.setPublie(false);
        p.setModifieLe(Instant.now());
        devisService.cloturerPourRetrait(p);
        journal.journaliser(admin, "PROJET_RETIRE", "Projet", id, motif);
        notificationService.notifier(p.getClient(), "Projet retiré",
                "L'équipe Gida Jari a retiré votre projet " + p.getTitre() + " : " + motif, "/projets/" + id);
        return projetRepository.save(p);
    }

    /** Remet en ligne un projet retire ou en brouillon (sans chantier). */
    @Transactional
    public Projet remettreEnLigne(String id, User admin) {
        Projet p = getProjet(id);
        if (p.getStatut() != ProjetStatus.RETIRE && p.getStatut() != ProjetStatus.BROUILLON) {
            throw new IllegalStateException("Ce projet est déjà en ligne ou a un chantier");
        }
        p.setStatut(ProjetStatus.PUBLIE);
        p.setPublie(true);
        journal.journaliser(admin, "PROJET_REMIS_EN_LIGNE", "Projet", id, null);
        return projetRepository.save(p);
    }

    // ================================================================== devis et propositions

    @Transactional(readOnly = true)
    public Page<DevisResume> devis(String q, DevisStatus statut, int page, int taille) {
        String nq = norm(q);
        List<DevisResume> lignes = devisRepository.findAll().stream()
                .filter(d -> statut == null || d.getStatut() == statut)
                .sorted(Comparator.comparing(Devis::getCreatedAt).reversed())
                .map(this::devisResume)
                .filter(d -> nq.isEmpty() || norm(d.projetTitre()).contains(nq) || norm(d.prestataire().nom()).contains(nq)
                        || norm(d.client().nom()).contains(nq))
                .toList();
        return paginer(lignes, page, taille);
    }

    @Transactional(readOnly = true)
    public Devis devisDetail(String id) {
        Devis d = devisRepository.findById(id).orElseThrow(() -> new RessourceIntrouvableException("Devis introuvable"));
        d.getEtapes().size();
        return d;
    }

    /** Retire un devis encore actif (abus, erreur grossiere) ; les deux parties sont prevenues. */
    @Transactional
    public DevisResume retirerDevis(String id, String motif, User admin) {
        Devis d = devisDetail(id);
        if (!DevisService.ACTIFS.contains(d.getStatut())) {
            throw new IllegalStateException("Ce devis n'est plus actif (" + d.getStatut() + ")");
        }
        d.setStatut(DevisStatus.RETIRE);
        devisRepository.save(d);
        journal.journaliser(admin, "DEVIS_RETIRE", "Devis", id, motif);
        String texte = "L'équipe Gida Jari a retiré le devis de " + Fiches.nom(d.getPrestataire()) + " pour "
                + d.getProjet().getTitre() + " : " + motif;
        notificationService.notifier(d.getPrestataire(), "Devis retiré", texte, "/devis/" + id);
        notificationService.notifier(d.getProjet().getClient(), "Devis retiré", texte, "/projets/" + d.getProjet().getId());
        return devisResume(d);
    }

    @Transactional(readOnly = true)
    public Page<PropositionResume> propositions(String q, PropositionEtudeStatus statut, int page, int taille) {
        String nq = norm(q);
        List<PropositionResume> lignes = propositionRepository.findAll().stream()
                .filter(p -> statut == null || p.getStatut() == statut)
                .sorted(Comparator.comparing(PropositionEtude::getCreatedAt).reversed())
                .map(this::propositionResume)
                .filter(p -> nq.isEmpty() || norm(p.projetTitre()).contains(nq) || norm(p.expert().nom()).contains(nq)
                        || norm(p.titre()).contains(nq))
                .toList();
        return paginer(lignes, page, taille);
    }

    @Transactional
    public PropositionResume retirerProposition(String id, String motif, User admin) {
        PropositionEtude p = propositionRepository.findById(id)
                .orElseThrow(() -> new RessourceIntrouvableException("Proposition introuvable"));
        if (!EnumSet.of(PropositionEtudeStatus.BROUILLON, PropositionEtudeStatus.ENVOYEE).contains(p.getStatut())) {
            throw new IllegalStateException("Cette proposition n'est plus active");
        }
        p.setStatut(PropositionEtudeStatus.RETIREE);
        propositionRepository.save(p);
        journal.journaliser(admin, "PROPOSITION_RETIREE", "PropositionEtude", id, motif);
        notificationService.notifier(p.getExpert(), "Proposition retirée",
                "L'équipe Gida Jari a retiré votre proposition pour " + p.getProjet().getTitre() + " : " + motif,
                "/propositions/" + id);
        return propositionResume(p);
    }

    // ================================================================== chantiers

    /**
     * Annule un chantier avant tout depot (B6 : "Annule" = accord des deux avant tout depot, ou
     * mediation). Apres un depot, l'argent se regle par une reclamation. Le projet revient "Publie".
     */
    @Transactional
    public ChantierResume annulerChantier(String id, String motif, User admin) {
        EscrowTransaction t = escrowRepository.findById(id)
                .orElseThrow(() -> new RessourceIntrouvableException("Chantier introuvable"));
        if (TERMINAUX.contains(t.getStatut())) {
            throw new IllegalStateException("Ce chantier est déjà terminé ou annulé");
        }
        if (t.montantDeposeFcfa() > 0) {
            throw new IllegalStateException("De l'argent est déjà déposé : passez par une réclamation sur l'étape concernée");
        }
        t.setStatut(EscrowStatus.REFUNDED);
        t.setUpdatedAt(Instant.now());
        for (EscrowMilestone m : t.getMilestones()) {
            if (m.getJalon() != null) {
                m.getJalon().setStatut(JalonStatus.ANNULE);
                jalonRepository.save(m.getJalon());
            }
        }
        Projet p = t.getProjet();
        p.setStatut(ProjetStatus.PUBLIE);
        p.setPublie(true);
        projetRepository.save(p);
        escrowRepository.save(t);
        journal.journaliser(admin, "CHANTIER_ANNULE", "EscrowTransaction", id, motif);
        String texte = "L'équipe Gida Jari a annulé le chantier " + p.getTitre() + " : " + motif;
        notificationService.notifier(t.getPayeur(), "Chantier annulé", texte, "/projets/" + p.getId());
        notificationService.notifier(t.getBeneficiaire(), "Chantier annulé", texte, "/chantiers/" + id);
        return chantierResume(t, t.getPayeur().getId());
    }

    @Transactional(readOnly = true)
    public Page<ChantierResume> chantiers(String q, int page, int taille) {
        String nq = norm(q);
        List<ChantierResume> lignes = escrowRepository.findAll().stream()
                .sorted(Comparator.comparing(EscrowTransaction::getCreatedAt).reversed())
                .map(t -> chantierResume(t, t.getPayeur().getId()))
                .filter(c -> nq.isEmpty() || norm(c.projetTitre()).contains(nq) || norm(c.client().nom()).contains(nq)
                        || norm(c.prestataire().nom()).contains(nq))
                .toList();
        return paginer(lignes, page, taille);
    }

    // ================================================================== avis

    @Transactional(readOnly = true)
    public Page<AvisLigne> avis(Boolean masques, int page, int taille) {
        List<AvisLigne> lignes = notationRepository.findAllByOrderByCreatedAtDesc().stream()
                .filter(n -> masques == null || n.isMasque() == masques)
                .map(this::avis).toList();
        return paginer(lignes, page, taille);
    }

    /** Masque (avis injurieux, faux) ou reaffiche un avis ; la note du professionnel est recalculee. */
    @Transactional
    public AvisLigne changerVisibiliteAvis(String id, boolean visible, String motif, User admin) {
        Notation n = notationRepository.findById(id).orElseThrow(() -> new RessourceIntrouvableException("Avis introuvable"));
        if (!visible && (motif == null || motif.isBlank())) {
            throw new IllegalArgumentException("Indiquez pourquoi l'avis est masqué");
        }
        n.setMasque(!visible);
        n.setMotifMasquage(visible ? null : motif.trim());
        notationRepository.save(n);
        notationService.recalculerScore(n.getNotePour());
        journal.journaliser(admin, visible ? "AVIS_REAFFICHE" : "AVIS_MASQUE", "Notation", id, motif);
        return avis(n);
    }

    // ================================================================== produits des fournisseurs

    @Transactional(readOnly = true)
    public Page<ProduitLigne> produits(String q, Boolean visible, int page, int taille) {
        String nq = norm(q);
        List<ProduitLigne> lignes = produitRepository.findAll().stream()
                .filter(p -> visible == null || p.isActif() == visible)
                .sorted(Comparator.comparing(CatalogProduit::getCreatedAt).reversed())
                .map(this::produit)
                .filter(p -> nq.isEmpty() || norm(p.nom()).contains(nq) || norm(p.categorie()).contains(nq)
                        || norm(p.fournisseur().nom()).contains(nq))
                .toList();
        return paginer(lignes, page, taille);
    }

    @Transactional
    public ProduitLigne changerVisibiliteProduit(String id, boolean visible, String motif, User admin) {
        CatalogProduit p = produitRepository.findById(id).orElseThrow(() -> new RessourceIntrouvableException("Produit introuvable"));
        if (!visible && (motif == null || motif.isBlank())) {
            throw new IllegalArgumentException("Indiquez pourquoi le produit est masqué");
        }
        p.setActif(visible);
        produitRepository.save(p);
        journal.journaliser(admin, visible ? "PRODUIT_REAFFICHE" : "PRODUIT_MASQUE", "CatalogProduit", id, motif);
        if (!visible) {
            notificationService.notifier(p.getFournisseur(), "Produit masqué",
                    "L'équipe Gida Jari a masqué votre produit " + p.getNom() + " : " + motif, "/catalogue");
        }
        return produit(p);
    }

    // ================================================================== appels d'offres

    @Transactional(readOnly = true)
    public Page<AppelOffreLigne> appelsOffres(int page, int taille) {
        List<AppelOffreLigne> lignes = appelOffreRepository.findAll().stream()
                .sorted(Comparator.comparing(AppelOffre::getCreatedAt).reversed())
                .map(this::appelOffre).toList();
        return paginer(lignes, page, taille);
    }

    @Transactional
    public AppelOffreLigne cloturerAppelOffre(String id, String motif, User admin) {
        AppelOffre a = appelOffreRepository.findById(id)
                .orElseThrow(() -> new RessourceIntrouvableException("Appel d'offres introuvable"));
        if (a.getStatut() == AppelOffreStatus.CLOTURE || a.getStatut() == AppelOffreStatus.ATTRIBUE) {
            throw new IllegalStateException("Cet appel d'offres est déjà clos");
        }
        a.setStatut(AppelOffreStatus.CLOTURE);
        appelOffreRepository.save(a);
        journal.journaliser(admin, "APPEL_OFFRES_CLOTURE", "AppelOffre", id, motif);
        notificationService.notifier(a.getInstitution(), "Appel d'offres clos",
                "L'équipe Gida Jari a clos votre appel d'offres " + a.getTitre() + " : " + motif, "/appels-offres/" + id);
        return appelOffre(a);
    }

    // ================================================================== conversations

    /** Lecture d'une conversation (mediation, signalement) : chaque lecture est journalisee. */
    @Transactional
    public List<MessageLigne> messages(String conversationId, String motif, User admin) {
        Conversation c = conversationRepository.findById(conversationId)
                .orElseThrow(() -> new RessourceIntrouvableException("Conversation introuvable"));
        journal.journaliser(admin, "CONVERSATION_CONSULTEE", "Conversation", conversationId,
                (motif == null || motif.isBlank() ? "sans motif" : motif) + " - " + AdminVues.nom(c.getParticipantA())
                        + " / " + AdminVues.nom(c.getParticipantB()));
        return messageRepository.findByConversationIdOrderByCreatedAtAsc(conversationId).stream()
                .map(m -> new MessageLigne(m.getId(), Personne.de(m.getExpediteur()), m.getContenu(), m.isLu(), m.getCreatedAt()))
                .toList();
    }

    // ================================================================== outils

    /** Compteurs d'activite par utilisateur, calcules une fois par requete. */
    private record Compteurs(Map<String, Long> projets, Map<String, Long> devis, Map<String, Long> chantiers,
                             Map<String, Long> avis) {}

    private Compteurs compteurs() {
        Map<String, Long> projets = projetRepository.findAll().stream()
                .collect(Collectors.groupingBy(p -> p.getClient().getId(), Collectors.counting()));
        Map<String, Long> devis = devisRepository.findAll().stream()
                .filter(d -> d.getStatut() != DevisStatus.REMPLACE)
                .collect(Collectors.groupingBy(d -> d.getPrestataire().getId(), Collectors.counting()));
        Map<String, Long> chantiers = new HashMap<>();
        for (EscrowTransaction t : escrowRepository.findAll()) {
            chantiers.merge(t.getPayeur().getId(), 1L, Long::sum);
            chantiers.merge(t.getBeneficiaire().getId(), 1L, Long::sum);
            if (t.getIngenieurSuivi() != null) {
                chantiers.merge(t.getIngenieurSuivi().getId(), 1L, Long::sum);
            }
        }
        Map<String, Long> avis = notationRepository.findAll().stream().filter(n -> !n.isMasque())
                .collect(Collectors.groupingBy(n -> n.getNotePour().getId(), Collectors.counting()));
        return new Compteurs(projets, devis, chantiers, avis);
    }

    private UtilisateurLigne ligne(User u, Compteurs c) {
        Object o = Hibernate.unproxy(u);
        String metier = null, zone = null;
        if (o instanceof Artisan a) {
            metier = a.getCorpsDeMetier();
            zone = a.getZoneIntervention();
        } else if (o instanceof EntrepriseBTP e) {
            metier = e.getDomaineActivite();
        } else if (o instanceof IngenieurArchitecte i) {
            metier = i.getSpecialite();
        } else if (o instanceof FournisseurMateriaux f) {
            metier = f.getCategories();
            zone = f.getZonesLivraison();
        } else if (o instanceof ONGInstitution n) {
            metier = n.getTypeOrganisation();
        } else if (o instanceof ClientParticulier cp) {
            zone = cp.getAdresse();
        }
        long nbAvis = c.avis().getOrDefault(u.getId(), 0L);
        return new UtilisateurLigne(u.getId(), AdminVues.nom(u), u.getPhone(), u.getEmail(),
                u.getProfileType() != null ? u.getProfileType().name() : null,
                u.getKycLevel() != null ? u.getKycLevel().name() : null, Fiches.badges(u), u.isActif(), u.isCompteTest(),
                equipe.roleDeUtilisateur(u.getId()).map(Enum::name).orElse(null), metier, zone, u.getCreatedAt(),
                c.projets().getOrDefault(u.getId(), 0L), c.devis().getOrDefault(u.getId(), 0L),
                c.chantiers().getOrDefault(u.getId(), 0L), u.getWalletBalance() == null ? 0 : u.getWalletBalance(),
                nbAvis > 0 ? u.getProfileScore() : null, nbAvis);
    }

    /** Tous les champs de profil, pour la fiche admin (sauf mot de passe). */
    private static Map<String, Object> profil(User u) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("phone", u.getPhone());
        m.put("email", u.getEmail());
        m.put("phoneVerifie", u.isPhoneVerifie());
        m.put("languePreferee", u.getLanguePreferee());
        Object o = Hibernate.unproxy(u);
        if (o instanceof ClientParticulier c) {
            m.put("prenom", c.getPrenom());
            m.put("nom", c.getNom());
            m.put("adresse", c.getAdresse());
            m.put("typeClient", c.getTypeClient());
        } else if (o instanceof Artisan a) {
            m.put("prenom", a.getPrenom());
            m.put("nom", a.getNom());
            m.put("corpsDeMetier", a.getCorpsDeMetier());
            m.put("zoneIntervention", a.getZoneIntervention());
            m.put("tarifJournalierFcfa", a.getTarifJournalierFcfa());
            m.put("disponibilite", a.getDisponibilite());
        } else if (o instanceof EntrepriseBTP e) {
            m.put("nomCommercial", e.getNomCommercial());
            m.put("nif", e.getNif());
            m.put("rccm", e.getRccm());
            m.put("domaineActivite", e.getDomaineActivite());
            m.put("effectif", e.getEffectif());
        } else if (o instanceof IngenieurArchitecte i) {
            m.put("prenom", i.getPrenom());
            m.put("nom", i.getNom());
            m.put("specialite", i.getSpecialite());
            m.put("numeroOrdre", i.getNumeroOrdre());
            m.put("agrementMinisteriel", i.getAgrementMinisteriel());
        } else if (o instanceof FournisseurMateriaux f) {
            m.put("nomBoutique", f.getNomBoutique());
            m.put("nif", f.getNif());
            m.put("categories", f.getCategories());
            m.put("zonesLivraison", f.getZonesLivraison());
            m.put("fraisLivraisonFcfa", f.getFraisLivraisonFcfa());
        } else if (o instanceof ONGInstitution n) {
            m.put("raisonSociale", n.getRaisonSociale());
            m.put("nifOuRccm", n.getNifOuRccm());
            m.put("typeOrganisation", n.getTypeOrganisation());
            m.put("statutLegal", n.getStatutLegal());
            m.put("oddCible", n.getOddCible());
        }
        return m;
    }

    /** Applique un champ ; false si la cle n'existe pas pour ce profil. */
    private boolean appliquer(Object o, User u, String cle, String v) {
        switch (cle) {
            case "email" -> {
                if (v != null) {
                    String e = v.toLowerCase(Locale.ROOT);
                    if (!e.matches("[^@\\s]+@[^@\\s]+\\.[^@\\s]+")) {
                        throw new IllegalArgumentException("Email invalide");
                    }
                    userRepository.findByEmail(e).filter(x -> !x.getId().equals(u.getId())).ifPresent(x -> {
                        throw new IllegalStateException("Cet email est déjà utilisé par un autre compte");
                    });
                    u.setEmail(e);
                }
                return true;
            }
            case "languePreferee" -> {
                if (v != null && !v.equals("fr") && !v.equals("ha")) {
                    throw new IllegalArgumentException("Langue : fr ou ha");
                }
                u.setLanguePreferee(v == null ? "fr" : v);
                return true;
            }
            default -> {
            }
        }
        if (o instanceof ClientParticulier c) {
            switch (cle) {
                case "prenom" -> c.setPrenom(v);
                case "nom" -> c.setNom(v);
                case "adresse" -> c.setAdresse(v);
                case "typeClient" -> c.setTypeClient(v);
                default -> { return false; }
            }
            return true;
        }
        if (o instanceof Artisan a) {
            switch (cle) {
                case "prenom" -> a.setPrenom(v);
                case "nom" -> a.setNom(v);
                case "corpsDeMetier" -> a.setCorpsDeMetier(v);
                case "zoneIntervention" -> a.setZoneIntervention(v);
                case "tarifJournalierFcfa" -> a.setTarifJournalierFcfa(nombre(v));
                default -> { return false; }
            }
            return true;
        }
        if (o instanceof EntrepriseBTP e) {
            switch (cle) {
                case "nomCommercial" -> e.setNomCommercial(v);
                case "nif" -> e.setNif(v);
                case "rccm" -> e.setRccm(v);
                case "domaineActivite" -> e.setDomaineActivite(v);
                case "effectif" -> e.setEffectif(v == null ? null : nombre(v).intValue());
                default -> { return false; }
            }
            return true;
        }
        if (o instanceof IngenieurArchitecte i) {
            switch (cle) {
                case "prenom" -> i.setPrenom(v);
                case "nom" -> i.setNom(v);
                case "specialite" -> i.setSpecialite(v);
                case "numeroOrdre" -> i.setNumeroOrdre(v);
                case "agrementMinisteriel" -> i.setAgrementMinisteriel(v);
                default -> { return false; }
            }
            return true;
        }
        if (o instanceof FournisseurMateriaux f) {
            switch (cle) {
                case "nomBoutique" -> f.setNomBoutique(v);
                case "nif" -> f.setNif(v);
                case "categories" -> f.setCategories(v);
                case "zonesLivraison" -> f.setZonesLivraison(v);
                case "fraisLivraisonFcfa" -> f.setFraisLivraisonFcfa(nombre(v));
                default -> { return false; }
            }
            return true;
        }
        if (o instanceof ONGInstitution n) {
            switch (cle) {
                case "raisonSociale" -> n.setRaisonSociale(v);
                case "nifOuRccm" -> n.setNifOuRccm(v);
                case "typeOrganisation" -> n.setTypeOrganisation(v);
                case "statutLegal" -> n.setStatutLegal(v);
                case "oddCible" -> n.setOddCible(v);
                default -> { return false; }
            }
            return true;
        }
        return false;
    }

    private static Long nombre(String v) {
        if (v == null) {
            return null;
        }
        try {
            return Long.parseLong(v.replaceAll("[\\s.]", ""));
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Nombre attendu : " + v);
        }
    }

    private ProjetResume projetResume(Projet p) {
        return new ProjetResume(p.getId(), p.getTitre(), p.getStatut().name(), p.getLocalisation(), p.getBudgetEstimeFcfa(),
                devisService.nombreDevisRecus(p.getId()), p.getCreatedAt());
    }

    private DevisResume devisResume(Devis d) {
        return new DevisResume(d.getId(), d.getProjet().getId(), d.getProjet().getTitre(), Personne.de(d.getProjet().getClient()),
                Personne.de(d.getPrestataire()), d.getStatut().name(), d.getVersion(), d.getMontantTotalFcfa(), d.getDelai(),
                d.getEtapes().size(), d.getCreatedAt(), d.getValideJusquAu());
    }

    private PropositionResume propositionResume(PropositionEtude p) {
        return new PropositionResume(p.getId(), p.getProjet().getId(), p.getProjet().getTitre(),
                Personne.de(p.getProjet().getClient()), Personne.de(p.getExpert()), p.getTitre(),
                p.getStatut().name(), p.getMontantTotalFcfa(), p.getCreatedAt());
    }

    private ChantierResume chantierResume(EscrowTransaction t, String pourQui) {
        String role = t.getPayeur().getId().equals(pourQui) ? "CLIENT"
                : t.getBeneficiaire().getId().equals(pourQui) ? "PRESTATAIRE" : "INGENIEUR_SUIVI";
        long verse = t.getMilestones().stream().filter(EscrowMilestone::isLibere)
                .mapToLong(m -> m.aVerserFcfa() - (m.getRembourseFcfa() == null ? 0 : m.getRembourseFcfa())).sum();
        return new ChantierResume(t.getId(), t.getProjet().getId(), t.getProjet().getTitre(), role,
                Personne.de(t.getPayeur()), Personne.de(t.getBeneficiaire()),
                com.gidajari.dto.Chantiers.statut(t).name(),
                t.getMontantTotalFcfa() == null ? 0 : t.getMontantTotalFcfa(), t.montantDeposeFcfa(), verse, t.getCreatedAt());
    }

    private ReclamationResume reclamationResume(Reclamation r) {
        return new ReclamationResume(r.getId(), r.getEscrowTransaction().getId(), r.getEscrowTransaction().getProjet().getTitre(),
                r.getJalon().getOrdre(), Personne.de(r.getAuteur()), r.getMotif(), r.getStatut().name(),
                r.getDecision() == null ? null : r.getDecision().name(), r.getDecisionTexte(), r.getCreatedAt());
    }

    private AvisLigne avis(Notation n) {
        return new AvisLigne(n.getId(), n.getProjet().getTitre(), Personne.de(n.getNotePar()), Personne.de(n.getNotePour()),
                n.getScoreGlobal(), n.getCommentaire(), n.isMasque(), n.getMotifMasquage(), n.getCreatedAt());
    }

    private ProduitLigne produit(CatalogProduit p) {
        return new ProduitLigne(p.getId(), p.getNom(), p.getCategorie(), p.getUnite(), p.getPrixUnitaireFcfa(),
                p.getStockDisponible(), p.isActif(), Personne.de(p.getFournisseur()), p.getCreatedAt());
    }

    private AppelOffreLigne appelOffre(AppelOffre a) {
        return new AppelOffreLigne(a.getId(), a.getTitre(), Personne.de(a.getInstitution()), a.getStatut().name(),
                candidatureRepository.findByAppelOffreIdOrderByCreatedAtAsc(a.getId()).size(),
                a.getDateLimiteDepot(), a.getCreatedAt());
    }

    private User getUser(String id) {
        return userRepository.findById(id).orElseThrow(() -> new RessourceIntrouvableException("Utilisateur introuvable"));
    }

    private Projet getProjet(String id) {
        return projetRepository.findById(id).orElseThrow(() -> new RessourceIntrouvableException("Projet introuvable"));
    }

    private static <T> Page<T> paginer(List<T> lignes, int page, int taille) {
        int t = Math.max(1, Math.min(taille, 100));
        int debut = Math.min(Math.max(page, 0) * t, lignes.size());
        int fin = Math.min(debut + t, lignes.size());
        return new Page<>(lignes.subList(debut, fin), lignes.size(), page, t);
    }

    private static String norm(String s) {
        if (s == null) {
            return "";
        }
        return Normalizer.normalize(s, Normalizer.Form.NFD).replaceAll("\\p{M}", "").toLowerCase(Locale.ROOT).trim();
    }
}
