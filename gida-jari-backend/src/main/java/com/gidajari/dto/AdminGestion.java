package com.gidajari.dto;

import com.gidajari.dto.AdminVues.Personne;
import com.gidajari.entity.KYCSubmission;
import com.gidajari.entity.PortfolioItem;
import com.gidajari.entity.enums.KycLevel;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * Back-office "la main sur tout" : qui sont les utilisateurs, ce qu'ils font (projets, devis,
 * chantiers, avis, messages, documents, argent) et les actions de l'equipe sur les comptes et
 * sur le contenu. Contrairement aux vues publiques, l'administration voit telephones et emails.
 */
public final class AdminGestion {

    private AdminGestion() {
    }

    // ------------------------------------------------------------------ utilisateurs

    /** Une ligne de la liste "Utilisateurs". */
    public record UtilisateurLigne(String id, String nom, String phone, String email, String profileType,
                                   String kycLevel, List<String> badges, boolean actif, boolean compteTest,
                                   String adminRole, String metier, String zone, Instant inscritLe,
                                   long projets, long devis, long chantiers, long soldeFcfa,
                                   Double noteMoyenne, long nombreAvis) {}

    public record ProjetResume(String id, String titre, String statut, String localisation, Long budgetFcfa,
                               long devisRecus, Instant createdAt) {}

    public record DevisResume(String id, String projetId, String projetTitre, Personne client, Personne prestataire,
                              String statut, int version, long montantTotalFcfa, String delai, int etapes,
                              Instant createdAt, Instant valideJusquAu) {}

    public record PropositionResume(String id, String projetId, String projetTitre, Personne client, Personne expert,
                                    String titre, String statut, Long montantTotalFcfa, Instant createdAt) {}

    public record ChantierResume(String id, String projetId, String projetTitre, String role, Personne client,
                                 Personne prestataire, String statut, long montantTotalFcfa, long montantDeposeFcfa,
                                 long montantVerseFcfa, Instant createdAt) {}

    public record ReclamationResume(String id, String chantierId, String projetTitre, int etape, Personne auteur,
                                    String motif, String statut, String decision, String decisionTexte,
                                    Instant createdAt) {}

    public record AvisLigne(String id, String projetTitre, Personne auteur, Personne destinataire, Double note,
                            String commentaire, boolean masque, String motifMasquage, Instant createdAt) {}

    public record ProduitLigne(String id, String nom, String categorie, String unite, Long prixUnitaireFcfa,
                               Integer stock, boolean visible, Personne fournisseur, Instant createdAt) {}

    public record ConversationResume(String id, String projetTitre, Personne avec, long messages,
                                     Instant dernierMessage) {}

    public record MessageLigne(String id, Personne expediteur, String contenu, boolean lu, Instant createdAt) {}

    public record JournalLigne(String action, String detail, String admin, Instant date) {}

    public record ArgentResume(long soldeFcfa, long retireFcfa, long recuFcfa, long payeFcfa) {}

    public record AppelOffreLigne(String id, String titre, Personne institution, String statut, long candidatures,
                                  Instant dateLimite, Instant createdAt) {}

    /**
     * Une ligne de l'historique des verifications : qui a envoye quel document, pour quel niveau,
     * et quel membre de l'equipe l'a valide ou refuse, quand, avec quel commentaire.
     */
    public record KycLigne(String id, Personne utilisateur, String profileType, String niveauVise,
                           String typeDocument, String documentUrl, String statut, String commentaire,
                           Instant soumisLe, Instant traiteLe, Personne traitePar, String traiteParRole) {}

    /** Combien de decisions chaque membre de l'equipe a prises. */
    public record DecisionsMembre(Personne membre, String role, long approuves, long refuses, long decisionsDirectes) {}

    public record KycHistorique(AdminVues.Page<KycLigne> page, Map<String, Long> parStatut,
                                List<DecisionsMembre> parMembre) {}

    /** Fiche complete d'un utilisateur : qui il est et tout ce qu'il fait sur la plateforme. */
    public record UtilisateurFiche(UtilisateurLigne resume, Map<String, Object> profil, String motifSuspension,
                                   Instant suspenduLe, ArgentResume argent,
                                   List<ProjetResume> projets, List<DevisResume> devis,
                                   List<PropositionResume> propositions, List<ChantierResume> chantiers,
                                   List<ReclamationResume> reclamations, List<KycLigne> documents,
                                   List<AvisLigne> avisRecus, List<AvisLigne> avisDonnes,
                                   List<ProduitLigne> produits, List<AppelOffreLigne> appelsOffres,
                                   List<AdminVues.RetraitLigne> retraits, List<PortfolioItem> vitrine,
                                   List<ConversationResume> conversations, List<JournalLigne> historiqueAdmin) {}

    // ------------------------------------------------------------------ requetes

    /** Suspendre (actif = false, motif obligatoire) ou reactiver un compte. */
    public record StatutCompteRequest(@NotNull Boolean actif, @Size(max = 1000) String motif) {}

    /**
     * Correction du profil par l'equipe : seuls les champs fournis changent. Les cles possibles
     * dependent du profil (nom, prenom, adresse, email, corpsDeMetier, zoneIntervention,
     * nomCommercial, domaineActivite, specialite, nomBoutique, zonesLivraison, raisonSociale...).
     */
    public record ProfilRequest(@NotNull Map<String, String> champs) {}

    public record NiveauRequest(@NotNull KycLevel niveau, @NotBlank @Size(max = 1000) String motif) {}

    public record MessageEquipeRequest(@NotBlank @Size(max = 120) String titre,
                                       @NotBlank @Size(max = 2000) String message) {}

    /** Motif obligatoire de toute action de moderation (visible dans le journal et prevenu a l'auteur). */
    public record MotifAdminRequest(@NotBlank @Size(max = 1000) String motif) {}

    public record VisibiliteRequest(@NotNull Boolean visible, @Size(max = 1000) String motif) {}

    public record MotDePasseTemporaire(String userId, String motDePasseTemporaire, String consigne) {}
}
