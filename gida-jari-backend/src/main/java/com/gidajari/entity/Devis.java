package com.gidajari.entity;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.gidajari.entity.enums.DevisStatus;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * Devis d'une entreprise BTP ou d'un artisan sur le projet d'un client (RG-14) : au moins une
 * etape (libelle, montant, duree), total calcule par le serveur, delai, ce qui est compris ou
 * non, validite 30 jours par defaut. Un prestataire n'a qu'un devis actif par projet (RG-15).
 */
@Entity
@JsonIgnoreProperties({"hibernateLazyInitializer", "handler"})
@Table(name = "devis")
@Getter
@Setter
@NoArgsConstructor
public class Devis {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private String id;

    @JsonIgnore
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "projet_id", nullable = false)
    private Projet projet;

    @JsonIgnore
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "prestataire_id", nullable = false)
    private User prestataire;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private DevisStatus statut = DevisStatus.ENVOYE;

    /** 1 pour le premier devis, +1 a chaque remplacement par le meme prestataire (RG-15). */
    @Column(nullable = false)
    private Integer version = 1;

    @Column(name = "montant_total_fcfa", nullable = false)
    private Long montantTotalFcfa;

    /** Delai global annonce : "3 mois", "45 jours"... */
    @Column(nullable = false)
    private String delai;

    @Column(columnDefinition = "TEXT")
    private String compris;

    @Column(name = "non_compris", columnDefinition = "TEXT")
    private String nonCompris;

    /** Mot d'accompagnement du prestataire. */
    @Column(columnDefinition = "TEXT")
    private String message;

    @Column(name = "valide_jusqu_au", nullable = false)
    private Instant valideJusquAu;

    /** Cle unique d'envoi : un double appui sur "Envoyer" ne cree qu'un devis (RG-20). */
    @JsonIgnore
    @Column(name = "cle_envoi", unique = true, length = 80)
    private String cleEnvoi;

    private Instant vuLe;
    private Instant accepteLe;
    /** Limite pour que le prestataire confirme apres l'acceptation (48 h par defaut, RG-17). */
    private Instant echeanceConfirmation;
    private Instant confirmeLe;

    /** Chantier cree a la confirmation. */
    @Column(name = "escrow_transaction_id", length = 36)
    private String escrowTransactionId;

    @OneToMany(mappedBy = "devis", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("ordre ASC")
    private List<DevisEtape> etapes = new ArrayList<>();

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    private Instant updatedAt;

    @JsonProperty("projetId")
    public String idDuProjet() {
        return projet != null ? projet.getId() : null;
    }

    @JsonProperty("projetTitre")
    public String titreDuProjet() {
        return projet != null ? projet.getTitre() : null;
    }

    @JsonProperty("prestataireId")
    public String idDuPrestataire() {
        return prestataire != null ? prestataire.getId() : null;
    }

    @JsonProperty("nombreEtapes")
    public int nombreEtapes() {
        return etapes.size();
    }

    @PreUpdate
    public void preUpdate() {
        this.updatedAt = Instant.now();
    }
}
