package com.gidajari.entity;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.gidajari.entity.enums.ProjetStatus;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * Entite P1 - Projet (chantier) publie par un client ou une institution.
 * Composition: Projet o-- Jalon (les jalons n'existent pas sans le projet).
 */
@Entity
@JsonIgnoreProperties({"hibernateLazyInitializer", "handler"})
@Table(name = "projet")
@Getter
@Setter
@NoArgsConstructor
public class Projet {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private String id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "client_id", nullable = false)
    private User client;

    private String titre;

    @Column(columnDefinition = "TEXT")
    private String description;

    private String typeProjet; // construction, extension, refection, amenagement...

    private String localisation;

    private Long budgetEstimeFcfa;

    /** Garde en phase avec statut (PUBLIE) pour les ecrans existants. */
    private boolean publie = false;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private ProjetStatus statut = ProjetStatus.BROUILLON;

    /** Ville ou commune (RG-11). */
    private String ville;

    private String quartier;

    /** Delai souhaite par le client, en clair : "4 mois", "avant la saison des pluies"... */
    private String delaiSouhaite;

    /** 0 a 6 photos (URL renvoyees par /api/files), separees par des virgules. */
    @JsonIgnore
    @Column(columnDefinition = "TEXT")
    private String photos;

    private Instant modifieLe;

    @JsonProperty("photos")
    public List<String> listePhotos() {
        if (photos == null || photos.isBlank()) {
            return List.of();
        }
        return java.util.Arrays.stream(photos.split(",")).map(String::trim).filter(x -> !x.isEmpty()).toList();
    }

    /** Ce que voit un prestataire du client sur la carte du projet : prenom et initiale (RG-13). */
    @JsonProperty("clientResume")
    public String clientResume() {
        return com.gidajari.dto.Fiches.prenomInitiale(client);
    }

    @OneToMany(mappedBy = "projet", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<Jalon> jalons = new ArrayList<>();

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt = Instant.now();
}
