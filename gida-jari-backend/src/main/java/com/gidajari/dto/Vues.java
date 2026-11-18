package com.gidajari.dto;

import com.gidajari.entity.Devis;
import com.gidajari.entity.EscrowTransaction;
import com.gidajari.entity.Projet;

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
                            String nom, java.util.List<String> badges, long messagesNonLus) {}

    /**
     * Un devis tel que le client le compare (RG-16) et le recapitulatif avant "Accepter ce devis"
     * (RG-17) : prestataire, badges, note, total, etapes, delai, commission prelevee sur les
     * versements (D-03) et ce que le prestataire touchera. conversationId : bouton "Ecrire" (RG-33).
     */
    public record DevisVue(Devis devis, Fiches.Personne prestataire, String libelleNote, Double noteMoyenne,
                           long nombreAvis, long commissionFcfa, long montantNetPrestataireFcfa,
                           String conversationId) {}

    /** Configuration publique lue par l'application au demarrage (D-04, RG-23). */
    public record ConfigurationVue(boolean modeDemonstration, String bandeau, boolean paiementActif,
                                   int validiteDevisJours, int delaiConfirmationHeures,
                                   int delaiMediationHeures, int photosProjetMax) {}

    /** Telephones des deux parties d'un chantier, visibles apres l'acceptation du devis (RG-34). */
    public record ContactsVue(Fiches.Personne client, String telephoneClient,
                              Fiches.Personne prestataire, String telephonePrestataire,
                              Fiches.Personne ingenieurSuivi, String telephoneIngenieur) {}
}
