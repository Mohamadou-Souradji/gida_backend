package com.gidajari.entity;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.gidajari.entity.enums.DecisionReclamation;
import com.gidajari.entity.enums.ReclamationStatus;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;

/**
 * Reclamation sur UNE etape d'un chantier (RG-28) : seul le versement de cette etape est
 * suspendu (D-06) ; l'auteur peut la retirer tant qu'elle n'est pas resolue ; l'admin la clot
 * par une decision ecrite visible des deux parties (RG-30).
 */
@Entity
@JsonIgnoreProperties({"hibernateLazyInitializer", "handler"})
@Table(name = "reclamation")
@Getter
@Setter
@NoArgsConstructor
public class Reclamation {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private String id;

    @JsonIgnore
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "escrow_transaction_id", nullable = false)
    private EscrowTransaction escrowTransaction;

    @JsonIgnore
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "jalon_id", nullable = false)
    private Jalon jalon;

    @JsonIgnore
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "auteur_id", nullable = false)
    private User auteur;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String motif;

    /** Photos facultatives (URL separees par des virgules). */
    @Column(columnDefinition = "TEXT")
    private String photos;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private ReclamationStatus statut = ReclamationStatus.OUVERTE;

    @Enumerated(EnumType.STRING)
    @Column(length = 20)
    private DecisionReclamation decision;

    @Column(columnDefinition = "TEXT")
    private String decisionTexte;

    /** Pour une decision PARTAGER : part versee au prestataire (avant commission). */
    private Long montantPrestataireFcfa;

    @JsonIgnore
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "decide_par_id")
    private User decidePar;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    private Instant prisEnChargeLe;
    private Instant closLe;

    @JsonProperty("chantierId")
    public String idDuChantier() {
        return escrowTransaction != null ? escrowTransaction.getId() : null;
    }

    @JsonProperty("etapeId")
    public String idDeLEtape() {
        return jalon != null ? jalon.getId() : null;
    }

    @JsonProperty("etapeNumero")
    public Integer numeroEtape() {
        return jalon != null ? jalon.getOrdre() : null;
    }

    @JsonProperty("auteurId")
    public String idDeLAuteur() {
        return auteur != null ? auteur.getId() : null;
    }
}
