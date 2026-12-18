package com.gidajari.entity;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.gidajari.entity.enums.ProcesVerbalType;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;

/**
 * Proces-verbal (DC-04) : constat d'etape a chaque validation ou demande de correction (CT-10),
 * reception des travaux avec ou sans reserves et delai pour les lever (CT-11). Genere, jamais
 * redige ; contenu fige a la creation.
 */
@Entity
@JsonIgnoreProperties({"hibernateLazyInitializer", "handler"})
@Table(name = "proces_verbal")
@Getter
@Setter
@NoArgsConstructor
public class ProcesVerbal {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private String id;

    @Column(nullable = false, unique = true, length = 30)
    private String numero;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private ProcesVerbalType type;

    @JsonIgnore
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "escrow_transaction_id", nullable = false)
    private EscrowTransaction escrowTransaction;

    @JsonIgnore
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "jalon_id")
    private Jalon jalon;

    /** VALIDEE, CORRECTION_DEMANDEE, SANS_RESERVES, AVEC_RESERVES. */
    @Column(nullable = false, length = 30)
    private String decision;

    @Column(columnDefinition = "TEXT")
    private String motif;

    /** Reserves de la reception, une par ligne. */
    @Column(columnDefinition = "TEXT")
    private String reserves;

    private Integer delaiLeveeJours;
    private Instant reservesLeveesLe;

    @JsonIgnore
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "auteur_id")
    private User auteur;

    /** Validation automatique (sans reponse du client dans le delai). */
    private boolean automatique;

    @JsonIgnore
    @Column(nullable = false, columnDefinition = "TEXT")
    private String contenu;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt = Instant.now();
}
