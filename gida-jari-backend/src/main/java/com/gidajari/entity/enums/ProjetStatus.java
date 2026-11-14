package com.gidajari.entity.enums;

/** Statuts d'un projet (dossier de mise a jour, B6). */
public enum ProjetStatus {
    /** Enregistre, pas encore visible des prestataires. */
    BROUILLON,
    /** Visible des prestataires ; recoit des devis. */
    PUBLIE,
    /** Un devis est accepte puis confirme : le chantier existe. */
    PRESTATAIRE_CHOISI,
    /** Toutes les etapes sont versees. */
    TERMINE,
    /** Retire par le client avant tout chantier. */
    RETIRE
}
