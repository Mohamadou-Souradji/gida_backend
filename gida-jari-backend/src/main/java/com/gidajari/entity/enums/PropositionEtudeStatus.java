package com.gidajari.entity.enums;

/** Statut d'une proposition d'etude envoyee par un Ingenieur/Architecte. */
public enum PropositionEtudeStatus {
    BROUILLON,
    ENVOYEE,
    ACCEPTEE,
    REFUSEE,
    /** Remplacee par une nouvelle proposition du meme ingenieur sur le meme projet (RG-15, RG-19). */
    REMPLACEE,
    /** Retiree par l'ingenieur avant la decision du client. */
    RETIREE
}
