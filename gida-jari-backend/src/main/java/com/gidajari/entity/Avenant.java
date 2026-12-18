package com.gidajari.entity;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.gidajari.entity.enums.AvenantStatus;
import com.gidajari.entity.enums.AvenantType;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;

/**
 * Avenant (DC-03, CT-08, R-12) : seule facon de changer un prix, une etape ou un delai apres la
 * signature. Propose par une partie, accepte par l'autre. Une etape ajoutee est financee avant
 * d'etre executee (R-04).
 */
@Entity
@JsonIgnoreProperties({"hibernateLazyInitializer", "handler"})
@Table(name = "avenant")
@Getter
@Setter
@NoArgsConstructor
public class Avenant {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private String id;

    @JsonIgnore
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "contrat_id", nullable = false)
    private Contrat contrat;

    @Column(nullable = false)
    private Integer numero;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private AvenantType type;

    @JsonIgnore
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "propose_par_id", nullable = false)
    private User proposePar;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String motif;

    /** Etape modifiee (MODIF_ETAPE). */
    @JsonIgnore
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "jalon_id")
    private Jalon jalon;

    private String libelle;
    private Long montantFcfa;
    private Integer dureeJours;
    private String nouveauDelai;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private AvenantStatus statut = AvenantStatus.PROPOSE;

    /** Avant / apres, fige a l'acceptation. */
    @JsonIgnore
    @Column(columnDefinition = "TEXT")
    private String contenu;

    @JsonIgnore
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "decide_par_id")
    private User decidePar;

    private Instant decideLe;

    @Column(columnDefinition = "TEXT")
    private String motifRefus;

    @JsonIgnore
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "nouveau_jalon_id")
    private Jalon nouveauJalon;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt = Instant.now();
}
