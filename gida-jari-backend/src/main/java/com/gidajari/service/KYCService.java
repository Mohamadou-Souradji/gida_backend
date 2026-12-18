package com.gidajari.service;

import com.gidajari.entity.Artisan;
import com.gidajari.entity.ClientParticulier;
import com.gidajari.entity.EntrepriseBTP;
import com.gidajari.entity.FournisseurMateriaux;
import com.gidajari.entity.IngenieurArchitecte;
import com.gidajari.entity.KYCSubmission;
import com.gidajari.entity.ONGInstitution;
import com.gidajari.entity.User;
import com.gidajari.entity.enums.KycLevel;
import com.gidajari.repository.KYCSubmissionRepository;
import com.gidajari.repository.UserRepository;
import com.gidajari.service.exception.KycInsuffisantException;
import com.gidajari.service.exception.RessourceIntrouvableException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;

/**
 * Service KYC progressif (7 niveaux, voir Architecture Globale V3, section 5.1).
 * L'acces aux fonctionnalites de mise en relation et de paiement est
 * conditionne par le niveau KYC requis (regle de gestion n4).
 *
 * Progression :
 *  - NIVEAU_1 : automatique a la verification OTP du telephone ;
 *  - NIVEAU_2 : automatique quand le profil (identite declaree) est complete ;
 *  - NIVEAU_3 a 6 : sur soumission de documents, validee par un administrateur.
 */
@Service
@RequiredArgsConstructor
public class KYCService {

    public static final String EN_ATTENTE = "EN_ATTENTE";
    public static final String APPROUVE = "APPROUVE";
    public static final String REJETE = "REJETE";

    private final KYCSubmissionRepository kycSubmissionRepository;
    private final UserRepository userRepository;
    private final AdminJournalService journal;
    private final NotificationService notificationService;
    private final org.springframework.context.ApplicationEventPublisher evenements;
    private final AdminEquipeService equipe;
    private final FileStorageService fichiers;

    /** Statut d'une decision directe de l'equipe (sans document), tracee dans l'historique. */
    public static final String DECISION_EQUIPE = "DECISION_EQUIPE";

    @Transactional
    public KYCSubmission soumettre(KYCSubmission submission) {
        submission.setTypeDocument(typeValide(submission.getNiveauVise(), submission.getTypeDocument()));
        if (submission.getNiveauVise().ordinal() <= KycLevel.NIVEAU_2_IDENTITE_DECLAREE.ordinal()) {
            throw new IllegalArgumentException(
                    "Les niveaux 1 et 2 sont automatiques (téléphone vérifié, profil complété) : "
                            + "soumettez un document pour le niveau 3 ou plus.");
        }
        submission.setStatut(EN_ATTENTE);
        KYCSubmission saved = kycSubmissionRepository.save(submission);
        // Alerte a l'equipe qui decide les verifications (super-admins et operateurs KYC).
        User u = saved.getUser();
        String texte = com.gidajari.dto.Fiches.nom(u) + " (" + libelleProfil(u) + ") a envoyé un document à vérifier : "
                + saved.getTypeDocument() + ".";
        for (User admin : equipe.comptesAvecRole(java.util.EnumSet.of(
                com.gidajari.entity.enums.AdminRole.SUPER_ADMIN, com.gidajari.entity.enums.AdminRole.OPERATEUR_KYC))) {
            if (!admin.getId().equals(u.getId())) {
                notificationService.notifier(admin, "Document à vérifier", texte, "/admin/kyc");
            }
        }
        return saved;
    }

    /**
     * VC-02 : un document envoye par erreur se supprime tant qu'il est en attente ; le fichier est
     * efface du stockage. L'equipe n'en garde aucune trace.
     */
    @Transactional
    public void supprimerParAuteur(String submissionId, User auteur) {
        KYCSubmission s = getEnAttente(submissionId);
        if (!s.getUser().getId().equals(auteur.getId())) {
            throw new com.gidajari.service.exception.AccesRefuseException("Ce document ne vous appartient pas");
        }
        fichiers.supprimer(s.getDocumentUrl());
        kycSubmissionRepository.delete(s);
    }

    /** VC-02 : remplacer le fichier (et son type) tant que le document est en attente. */
    @Transactional
    public KYCSubmission remplacerParAuteur(String submissionId, User auteur, String typeDocument, String documentUrl) {
        KYCSubmission s = getEnAttente(submissionId);
        if (!s.getUser().getId().equals(auteur.getId())) {
            throw new com.gidajari.service.exception.AccesRefuseException("Ce document ne vous appartient pas");
        }
        if (documentUrl == null || documentUrl.isBlank()) {
            throw new IllegalArgumentException("Choisissez le nouveau fichier");
        }
        if (typeDocument != null && !typeDocument.isBlank()) {
            typeDocument = typeValide(s.getNiveauVise(), typeDocument);
        }
        fichiers.supprimer(s.getDocumentUrl());
        s.setDocumentUrl(documentUrl.trim());
        if (typeDocument != null && !typeDocument.isBlank()) {
            s.setTypeDocument(typeDocument.trim());
        }
        return kycSubmissionRepository.save(s);
    }

    /**
     * A12 : types de document acceptes pour chaque niveau. Un passeport n'est pas un document
     * professionnel, un NIF n'est pas une piece d'identite.
     */
    public static final java.util.Map<KycLevel, java.util.List<String>> TYPES = java.util.Map.of(
            KycLevel.NIVEAU_3_PIECE_IDENTITE, java.util.List.of("Carte d'identité", "Passeport", "Carte consulaire", "Permis de conduire"),
            KycLevel.NIVEAU_4_JUSTIFICATIF_DOMICILE, java.util.List.of("Facture d'eau ou d'électricité", "Certificat de résidence", "Contrat de bail"),
            KycLevel.NIVEAU_5_DOCUMENTS_PROFESSIONNELS, java.util.List.of("NIF", "RCCM", "Agrément", "Diplôme", "Statuts", "Carte professionnelle"));

    static String typeValide(KycLevel niveau, String type) {
        java.util.List<String> admis = TYPES.get(niveau);
        if (admis == null) {
            return type;
        }
        String t = type == null ? "" : type.trim();
        for (String a : admis) {
            if (a.equalsIgnoreCase(t) || (a.equals("Carte d'identité") && t.equalsIgnoreCase("CNI"))) {
                return a;
            }
        }
        throw new IllegalArgumentException("Pour ce niveau, le document doit être : " + String.join(", ", admis) + ".");
    }

    /** A1 : personne ne decide de ses propres documents, meme avec des droits d'administration. */
    private static void exigerAutreMembre(KYCSubmission s, User admin) {
        if (s.getUser().getId().equals(admin.getId())) {
            throw new com.gidajari.service.exception.AccesRefuseException(
                    "Vous ne pouvez pas décider de vos propres documents : un autre membre de l'équipe doit le faire.");
        }
    }

    @Transactional
    public KYCSubmission approuver(String submissionId, User admin) {
        KYCSubmission s = getEnAttente(submissionId);
        exigerAutreMembre(s, admin);
        s.setStatut(APPROUVE);
        s.setValideParAdmin(admin);
        s.setTraiteLe(Instant.now());

        User user = s.getUser();
        elever(user, s.getNiveauVise());
        journal.journaliser(admin, "KYC_APPROUVE", "KYCSubmission", s.getId(),
                "Niveau " + s.getNiveauVise() + " accordé à " + user.getPhone());
        notificationService.notifier(user, "Document validé", texteValidation(s.getNiveauVise()), "/compte");
        evenements.publishEvent(new VerificationAccordee(user.getId(), s.getNiveauVise()));
        return kycSubmissionRepository.save(s);
    }

    @Transactional
    public KYCSubmission rejeter(String submissionId, User admin, String commentaire) {
        KYCSubmission s = getEnAttente(submissionId);
        exigerAutreMembre(s, admin);
        s.setStatut(REJETE);
        s.setValideParAdmin(admin);
        s.setCommentaireValidation(commentaire);
        s.setTraiteLe(Instant.now());
        journal.journaliser(admin, "KYC_REJETE", "KYCSubmission", s.getId(), commentaire);
        notificationService.notifier(s.getUser(), "Document refusé",
                "Votre document n'a pas pu être validé : " + commentaire + ". Vous pouvez en envoyer un autre.", "/compte/kyc");
        return kycSubmissionRepository.save(s);
    }

    /**
     * Decision directe de l'equipe sur le niveau (verification en agence, correction) : tracee comme
     * une ligne de l'historique des verifications, avec le membre de l'equipe qui l'a prise.
     */
    @Transactional
    public KYCSubmission enregistrerDecisionEquipe(User user, KycLevel niveau, User admin, String motif) {
        KYCSubmission s = new KYCSubmission();
        s.setUser(user);
        s.setNiveauVise(niveau);
        s.setTypeDocument("Décision de l'équipe");
        s.setStatut(DECISION_EQUIPE);
        s.setValideParAdmin(admin);
        s.setCommentaireValidation(motif);
        s.setTraiteLe(Instant.now());
        return kycSubmissionRepository.save(s);
    }

    private static String libelleProfil(User u) {
        if (u.getProfileType() == null) {
            return "sans profil";
        }
        return switch (u.getProfileType()) {
            case CLIENT_PARTICULIER -> "client";
            case ARTISAN -> "artisan";
            case ENTREPRISE_BTP -> "entreprise BTP";
            case INGENIEUR_ARCHITECTE -> "ingénieur / architecte";
            case FOURNISSEUR_MATERIAUX -> "fournisseur";
            case ONG_INSTITUTION -> "ONG / institution";
        };
    }

    /** Monte le niveau KYC d'un utilisateur (jamais de retrogradation). */
    @Transactional
    public void elever(User user, KycLevel niveau) {
        if (niveau.ordinal() > user.getKycLevel().ordinal()) {
            user.setKycLevel(niveau);
            userRepository.save(user);
        }
    }

    /**
     * Niveau 2 "identite declaree" : accorde automatiquement des que les champs
     * d'identite obligatoires du profil sont renseignes.
     */
    @Transactional
    public void verifierIdentiteDeclaree(User u) {
        boolean complet = false;
        if (u instanceof ClientParticulier c) {
            complet = rempli(c.getNom(), c.getPrenom());
        } else if (u instanceof Artisan a) {
            complet = rempli(a.getNom(), a.getPrenom(), a.getCorpsDeMetier(), a.getZoneIntervention());
        } else if (u instanceof EntrepriseBTP e) {
            complet = rempli(e.getNomCommercial(), e.getNif(), e.getRccm());
        } else if (u instanceof IngenieurArchitecte i) {
            complet = rempli(i.getNom(), i.getPrenom(), i.getNumeroOrdre());
        } else if (u instanceof FournisseurMateriaux f) {
            complet = rempli(f.getNomBoutique());
        } else if (u instanceof ONGInstitution o) {
            complet = rempli(o.getRaisonSociale(), o.getNifOuRccm());
        }
        if (complet) {
            elever(u, KycLevel.NIVEAU_2_IDENTITE_DECLAREE);
        }
    }

    private static boolean rempli(String... valeurs) {
        for (String v : valeurs) {
            if (v == null || v.isBlank()) {
                return false;
            }
        }
        return true;
    }

    /** Verifie qu'un utilisateur atteint au moins le niveau KYC requis pour une action donnee. */
    public boolean estAutorise(User user, KycLevel niveauRequis) {
        return user.getKycLevel().ordinal() >= niveauRequis.ordinal();
    }

    /**
     * Regle de gestion n4 (Cahier des Charges Technique) : bloque une action si
     * l'utilisateur n'atteint pas le niveau KYC requis (HTTP 403 KYC_INSUFFISANT).
     */
    public void exigerNiveau(User user, KycLevel niveauRequis) {
        if (!estAutorise(user, niveauRequis)) {
            throw new KycInsuffisantException(user.getKycLevel(), niveauRequis);
        }
    }

    public List<KYCSubmission> mesSoumissions(String userId) {
        return kycSubmissionRepository.findByUserIdOrderByCreatedAtDesc(userId);
    }

    public List<KYCSubmission> enAttente() {
        return kycSubmissionRepository.findByStatutOrderByCreatedAtAsc(EN_ATTENTE);
    }

    private KYCSubmission getEnAttente(String submissionId) {
        KYCSubmission s = kycSubmissionRepository.findById(submissionId)
                .orElseThrow(() -> new RessourceIntrouvableException("Soumission KYC introuvable: " + submissionId));
        if (!EN_ATTENTE.equals(s.getStatut())) {
            throw new IllegalStateException("Soumission déjà traitée (" + s.getStatut() + ")");
        }
        return s;
    }

    /** Texte simple, sans code technique (AN-14, C7). */
    static String texteValidation(KycLevel niveau) {
        if (niveau.ordinal() >= KycLevel.NIVEAU_5_DOCUMENTS_PROFESSIONNELS.ordinal()) {
            return "Vos documents professionnels sont validés. Vous avez le badge « Professionnel vérifié ».";
        }
        if (niveau == KycLevel.NIVEAU_4_JUSTIFICATIF_DOMICILE) {
            return "Votre justificatif de domicile est validé.";
        }
        if (niveau.ordinal() >= KycLevel.NIVEAU_3_PIECE_IDENTITE.ordinal()) {
            return "Votre pièce d'identité est validée. Vous avez le badge « Identité vérifiée ».";
        }
        return "Votre document est validé.";
    }

    /** Publie a l'approbation d'un document : libere les versements retenus (RG-09). */
    public record VerificationAccordee(String userId, KycLevel niveau) {}
}
