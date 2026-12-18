package com.gidajari.entity;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.gidajari.entity.enums.ContratStatus;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;

/**
 * Contrat de travaux (DC-01) genere a la confirmation du devis : CT-01 (entreprise BTP) ou CT-02
 * (artisan). Le contenu est fige a la generation (JSON) avec son empreinte ; il ne change plus,
 * sauf par avenant (R-12). Il garde la version des conditions generales (R-20).
 */
@Entity
@JsonIgnoreProperties({"hibernateLazyInitializer", "handler"})
@Table(name = "contrat")
@Getter
@Setter
@NoArgsConstructor
public class Contrat {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private String id;

    @Column(nullable = false, unique = true, length = 30)
    private String numero;

    /** CT-01 ou CT-02. */
    @Column(nullable = false, length = 10)
    private String type;

    @JsonIgnore
    @OneToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "escrow_transaction_id", nullable = false, unique = true)
    private EscrowTransaction escrowTransaction;

    @JsonIgnore
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "devis_id")
    private Devis devis;

    @Column(name = "cg_version", nullable = false, length = 20)
    private String cgVersion;

    @JsonIgnore
    @Column(nullable = false, columnDefinition = "TEXT")
    private String contenu;

    /** SHA-256 du contenu : preuve que le texte n'a pas change depuis la generation. */
    @Column(nullable = false, length = 64)
    private String empreinte;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private ContratStatus statut = ContratStatus.A_SIGNER;

    private Instant accepteClientLe;
    private Instant acceptePrestataireLe;
    private Instant signeLe;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt = Instant.now();
}
