package com.gidajari.entity;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** Etape d'un devis : elle deviendra une etape (jalon) du chantier, avec le meme montant (RG-18). */
@Entity
@JsonIgnoreProperties({"hibernateLazyInitializer", "handler"})
@Table(name = "devis_etape")
@Getter
@Setter
@NoArgsConstructor
public class DevisEtape {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private String id;

    @JsonIgnore
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "devis_id", nullable = false)
    private Devis devis;

    @Column(nullable = false)
    private Integer ordre;

    @Column(nullable = false, length = 200)
    private String libelle;

    @Column(name = "montant_fcfa", nullable = false)
    private Long montantFcfa;

    private Integer dureeJours;
}
