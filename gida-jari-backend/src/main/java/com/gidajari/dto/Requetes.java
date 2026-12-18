package com.gidajari.dto;

import com.gidajari.entity.enums.AdminRole;
import com.gidajari.entity.enums.EscrowStatus;
import com.gidajari.entity.enums.KycLevel;
import com.gidajari.entity.enums.NiveauCommission;
import com.gidajari.entity.enums.OperateurMobileMoney;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

import java.time.LocalDate;
import java.util.List;

/**
 * Corps de requete (entrees de l'API). Les controleurs n'acceptent jamais
 * directement une entite JPA en entree : on evite ainsi qu'un client force
 * un id, un statut ou un proprietaire (mass assignment).
 */
public final class Requetes {

    private Requetes() {
    }

    public record JalonRequest(@NotBlank String libelle, @NotNull @Positive Long montantFcfa) {}

    /**
     * Projet (RG-11) : titre, type de travaux, description, lieu (ville, quartier), delai souhaite,
     * budget facultatif, 0 a 6 photos. Aucune etape ni montant n'est demande : les etapes viennent
     * du devis accepte. "localisation" reste accepte pour les anciens ecrans (sinon calcule).
     */
    public record ProjetRequest(
            @NotBlank @Size(max = 200) String titre,
            @Size(max = 4000) String description,
            @NotBlank String typeProjet,
            String localisation,
            @Size(max = 120) String ville,
            @Size(max = 120) String quartier,
            @NotBlank(message = "Indiquez le délai souhaité") @Size(max = 80) String delaiSouhaite,
            Long budgetEstimeFcfa,
            @Size(max = 6, message = "6 photos au maximum") List<@NotBlank String> photos,
            @Valid List<JalonRequest> jalons) {}

    /** Modification d'un projet (RG-12) : chaque champ est facultatif. */
    public record ProjetModificationRequest(
            @Size(max = 200) String titre,
            @Size(max = 4000) String description,
            String typeProjet,
            @Size(max = 120) String ville,
            @Size(max = 120) String quartier,
            @Size(max = 80) String delaiSouhaite,
            Long budgetEstimeFcfa,
            @Size(max = 6, message = "6 photos au maximum") List<@NotBlank String> photos) {}

    /** Le client invite un professionnel a repondre sur un de ses projets (RG-45). */
    public record DemandeDevisRequest(@NotBlank String prestataireId, @Size(max = 2000) String message) {}

    /** Une etape d'un devis (RG-14). */
    public record DevisEtapeRequest(@NotBlank @Size(max = 200) String libelle,
                                    @NotNull @Positive Long montantFcfa,
                                    @Positive Integer dureeJours) {}

    /**
     * Devis (RG-14) : au moins une etape, delai, compris / non compris. Le total est calcule par le
     * serveur. cleEnvoi : identifiant genere par l'ecran a l'ouverture du formulaire ; un deuxieme
     * envoi avec la meme cle renvoie le devis deja cree (RG-20).
     */
    public record DevisRequest(@NotBlank String projetId,
                               @NotEmpty @Size(max = 30) @Valid List<DevisEtapeRequest> etapes,
                               @NotBlank @Size(max = 80) String delai,
                               @Size(max = 4000) String compris,
                               @Size(max = 4000) String nonCompris,
                               @Size(max = 2000) String message,
                               @Min(1) @Max(90) Integer validiteJours,
                               @Size(max = 80) String cleEnvoi,
                               @PositiveOrZero Long avanceMateriauxFcfa,
                               @PositiveOrZero Long avanceMainOeuvreFcfa) {}

    /** Mode demonstration : deposer l'etape suivante ou tout le chantier (RG-21). */
    public record DepotRequest(boolean toutesLesEtapes) {}

    /** Reclamation sur une etape (RG-28). */
    public record ReclamationRequest(@NotBlank String etapeId,
                                     @NotBlank @Size(max = 2000) String motif,
                                     @Size(max = 6) List<@NotBlank String> photos) {}

    /** Decision ecrite de Gida Jari sur une reclamation (RG-30). */
    public record DecisionReclamationRequest(@NotNull com.gidajari.entity.enums.DecisionReclamation decision,
                                             @NotBlank @Size(max = 2000) String texte,
                                             @Min(0) Long montantPrestataireFcfa) {}

    /** "Demander un prix" a un fournisseur (RG-37). */
    public record DemandePrixRequest(@NotNull @Positive Double quantite,
                                     @NotBlank @Size(max = 200) String lieu,
                                     LocalDate dateSouhaitee,
                                     @Size(max = 1000) String message) {}

    public record EngagementRequest(@NotBlank String beneficiaireId, NiveauCommission niveauCommission) {}

    public record PaiementRequest(@NotNull OperateurMobileMoney operateur, @NotBlank String numero) {}

    public record MotifRequest(@NotBlank @Size(max = 2000) String motif) {}

    public record ResolutionLitigeRequest(@NotNull EscrowStatus resolution, String commentaire) {}

    public record CallbackPaiementRequest(@NotBlank String reference, boolean succes) {}

    public record RetraitRequest(@NotNull OperateurMobileMoney operateur, @NotBlank String numero,
                                 @NotNull @Positive Long montantFcfa) {}

    public record AppelOffreRequest(@NotBlank String titre, @NotBlank String cahierDesChargesTexte,
                                    @NotNull LocalDate dateLimiteDepot) {}

    public record CandidatureRequest(@NotBlank String propositionTechnique,
                                     @NotNull @Positive Long montantPropositionFcfa) {}

    public record ProduitRequest(@NotBlank String nom, String categorie, String unite,
                                 @NotNull @Positive Long prixUnitaireFcfa, @Min(0) Integer stockDisponible,
                                 Boolean actif) {}

    public record PhaseRequest(@NotBlank String libelle, String description, @NotNull @Positive Long montantFcfa,
                               @Positive Integer dureeJours) {}

    /** Proposition d'etudes (RG-19, RG-20) : memes regles que le devis, avec des phases. */
    public record PropositionRequest(@NotBlank String projetId, @NotBlank String titre, String description,
                                     @NotEmpty @Valid List<PhaseRequest> phases,
                                     @Size(max = 80) String delai,
                                     @Size(max = 80) String cleEnvoi) {}

    public record NotationRequest(
            @NotBlank String projetId,
            @NotBlank String notePourId,
            @NotNull @Min(1) @Max(5) Integer qualite,
            @NotNull @Min(1) @Max(5) Integer delai,
            @NotNull @Min(1) @Max(5) Integer communication,
            @NotNull @Min(1) @Max(5) Integer respectBudget,
            @NotNull @Min(1) @Max(5) Integer proprete,
            @Size(max = 2000) String commentaire) {}

    public record NouveauMessageRequest(@NotBlank String destinataireId, String projetId,
                                        @NotBlank @Size(max = 4000) String contenu) {}

    /** Bouton "Ecrire" (RG-33) : ouvre la conversation (projet, deux personnes) sans envoyer de message. */
    public record OuvrirConversationRequest(@NotBlank String destinataireId, String projetId) {}

    public record MessageRequest(@NotBlank @Size(max = 4000) String contenu) {}

    public record PortfolioRequest(@NotBlank String titre, String description, @NotBlank String photoUrl) {}

    public record LangueRequest(@NotBlank String langue) {}

    public record KycDecisionRequest(String commentaire) {}

    /** Ajout d'un membre a l'equipe d'administration (super-admin uniquement). */
    public record MembreEquipeRequest(@NotBlank String phone, @Size(max = 120) String nom, @NotNull AdminRole role) {}

    /** Modification d'un membre : chaque champ est facultatif. */
    public record MembreEquipeModificationRequest(AdminRole role, Boolean actif, @Size(max = 120) String nom) {}

    public record KycSubmissionRequest(@NotNull KycLevel niveauVise, @NotBlank String typeDocument,
                                       @NotBlank String documentUrl) {}
}
