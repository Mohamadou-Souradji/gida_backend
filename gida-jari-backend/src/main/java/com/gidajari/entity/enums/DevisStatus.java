package com.gidajari.entity.enums;

/** Statuts d'un devis (B6). Un prestataire a un seul devis actif par projet (RG-15). */
public enum DevisStatus {
    /** Recu par le client. */
    ENVOYE,
    /** Le client l'a consulte. */
    VU,
    /** Le client l'a accepte ; le prestataire doit confirmer (RG-17). */
    ACCEPTE_EN_ATTENTE,
    /** Le prestataire a confirme : le chantier est cree avec les etapes du devis (RG-18). */
    CONFIRME,
    /** Refuse par le client, ou un autre devis du projet a ete confirme. */
    NON_RETENU,
    /** Retire par le prestataire avant acceptation (ou refus de confirmer). */
    RETIRE,
    /** Remplace par une nouvelle version du meme prestataire (RG-15). */
    REMPLACE,
    /** Date de validite depassee. */
    EXPIRE
}
