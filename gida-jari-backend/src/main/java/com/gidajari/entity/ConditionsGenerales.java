package com.gidajari.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;

/** Conditions generales d'utilisation et du paiement par etapes, tenues en versions (DC-07, R-20). */
@Entity
@Table(name = "conditions_generales")
@Getter
@Setter
@NoArgsConstructor
public class ConditionsGenerales {

    @Id
    @Column(length = 20)
    private String version;

    @Column(nullable = false, length = 200)
    private String titre;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String contenu;

    /** Points essentiels en quelques lignes (affiches avant la case a cocher). */
    @Column(columnDefinition = "TEXT")
    private String resume;

    @Column(name = "en_vigueur_le", nullable = false)
    private Instant enVigueurLe = Instant.now();

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt = Instant.now();
}
