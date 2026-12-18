package com.gidajari.dto;

import com.gidajari.entity.Devis;
import com.gidajari.entity.EscrowTransaction;
import com.gidajari.entity.Projet;

import java.util.List;

/** Reponses composees de l'API (en plus des entites serialisees directement). */
public final class Vues {

    private Vues() {
    }

    /** Projet + son sequestre actif/dernier (null si aucun prestataire n'est encore engage). */
    public record ProjetVue(Projet projet, EscrowTransaction escrow) {}

    /** Informations du compte connecte (dont le solde, jamais expose publiquement). */
    public record CompteVue(String id, String phone, String email, String profileType, String kycLevel,
                            Long walletBalance, Double profileScore, String languePreferee,
                            boolean admin, String adminRole, long notificationsNonLues,
                            String nom, java.util.List<String> badges, long messagesNonLus,
                            String cgVersionCourante, boolean cgAAccepter,
                            String photoUrl, String ville, String quartier, String paysResidence,
                            String espace, int profilCompletPct, String nomResponsable) {}

    /** Informations communes du profil (AP-02, AP-04) : photo ou logo, quartier, ville, pays de residence. */
    public record ProfilCommunRequest(@jakarta.validation.constraints.Size(max = 300) String photoUrl,
                                      @jakarta.validation.constraints.Size(max = 120) String ville,
                                      @jakarta.validation.constraints.Size(max = 120) String quartier,
                                      @jakarta.validation.constraints.Size(max = 80) String paysResidence) {}

    /**
     * Un devis tel que le client le compare (RG-16) et le recapitulatif avant "Accepter ce devis"
     * (RG-17) : prestataire, badges, note, total, etapes, delai, commission prelevee sur les
     * versements (D-03) et ce que le prestataire touchera. conversationId : bouton "Ecrire" (RG-33).
     */
    public record DevisVue(Devis devis, Fiches.Personne prestataire, String libelleNote, Double noteMoyenne,
                           long nombreAvis, long commissionFcfa, long montantNetPrestataireFcfa,
                           String conversationId, AvanceVue avance, Long depasseBudgetFcfa) {}

    /**
     * Avance d'un devis (DV-04) : montant, parts, plafond du prestataire et, pour chaque etape,
     * la part d'avance remboursee et ce que le client depose (R-10).
     */
    public record AvanceVue(long avanceFcfa, long materiauxFcfa, long mainOeuvreFcfa, Integer plafondPct,
                            double pourcentage, List<AvanceEtape> etapes) {}

    public record AvanceEtape(int ordre, String libelle, long montantFcfa, long avanceRembourseeFcfa,
                              long aDeposerFcfa, long avanceRestanteFcfa) {}

    /** Plafond d'avance du prestataire connecte (R-07), pour le formulaire de devis. */
    public record PlafondAvanceVue(int plafondPct, String niveau, String explication) {}

    /** Configuration publique lue par l'application au demarrage (D-04, RG-23). */
    public record ConfigurationVue(boolean modeDemonstration, String bandeau, boolean paiementActif,
                                   int validiteDevisJours, int delaiConfirmationHeures,
                                   int delaiMediationHeures, int photosProjetMax) {}

    /** Telephones des deux parties d'un chantier, visibles apres l'acceptation du devis (RG-34). */
    public record ContactsVue(Fiches.Personne client, String telephoneClient,
                              Fiches.Personne prestataire, String telephonePrestataire,
                              Fiches.Personne ingenieurSuivi, String telephoneIngenieur) {}
}
