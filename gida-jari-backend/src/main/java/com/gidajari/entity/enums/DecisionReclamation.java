package com.gidajari.entity.enums;

/** Decision de mediation sur l'etape en reclamation (D-06). */
public enum DecisionReclamation {
    /** L'etape est versee au prestataire (moins la commission). */
    VERSER,
    /** L'argent depose pour l'etape revient au client. */
    REMBOURSER,
    /** Une partie au prestataire, le reste rembourse au client. */
    PARTAGER,
    /** Aucun mouvement : l'etape reprend son cours (reclamation sans fondement). */
    REPRENDRE
}
