-- Gida Jari - V9 : plan de mise a niveau du 7 decembre 2026, version 0.9 (lots A et B)
-- DV-04 avance dans le devis (R-07, R-10) ; DC-01 contrat genere ; DC-03 avenant ;
-- DC-04 proces-verbaux ; DC-07 conditions generales en versions (R-20).

-- ----------------------------------------------------------------- DV-04 : avance dans le devis
ALTER TABLE devis ADD COLUMN avance_materiaux_fcfa BIGINT NOT NULL DEFAULT 0;
ALTER TABLE devis ADD COLUMN avance_main_oeuvre_fcfa BIGINT NOT NULL DEFAULT 0;
-- Plafond du prestataire au moment de l'envoi (20, 25 ou 30 %), garde pour le contrat.
ALTER TABLE devis ADD COLUMN plafond_avance_pct INTEGER;

ALTER TABLE escrow_transaction ADD COLUMN avance_materiaux_fcfa BIGINT NOT NULL DEFAULT 0;
ALTER TABLE escrow_transaction ADD COLUMN avance_main_oeuvre_fcfa BIGINT NOT NULL DEFAULT 0;
ALTER TABLE escrow_transaction ADD COLUMN receptionne_le TIMESTAMPTZ;

-- La tranche "Avance de demarrage" (etape 0) et, sur chaque etape, la part d'avance remboursee (R-10).
ALTER TABLE escrow_milestone ADD COLUMN avance BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE escrow_milestone ADD COLUMN avance_remboursee_fcfa BIGINT NOT NULL DEFAULT 0;

-- ----------------------------------------------------------------- DC-07 : conditions generales
CREATE TABLE conditions_generales (
    version        VARCHAR(20) PRIMARY KEY,
    titre          VARCHAR(200) NOT NULL,
    contenu        TEXT NOT NULL,
    resume         TEXT,
    en_vigueur_le  TIMESTAMPTZ NOT NULL DEFAULT now(),
    created_at     TIMESTAMPTZ NOT NULL DEFAULT now()
);
ALTER TABLE users ADD COLUMN cg_version VARCHAR(20);
ALTER TABLE users ADD COLUMN cg_acceptees_le TIMESTAMPTZ;

-- ----------------------------------------------------------------- DC-01 : contrat de travaux
CREATE TABLE contrat (
    id                      VARCHAR(36) PRIMARY KEY,
    numero                  VARCHAR(30) NOT NULL UNIQUE,
    type                    VARCHAR(10) NOT NULL,
    escrow_transaction_id   VARCHAR(36) NOT NULL UNIQUE REFERENCES escrow_transaction(id),
    devis_id                VARCHAR(36) REFERENCES devis(id),
    cg_version              VARCHAR(20) NOT NULL,
    contenu                 TEXT NOT NULL,
    empreinte               VARCHAR(64) NOT NULL,
    statut                  VARCHAR(20) NOT NULL,
    accepte_client_le       TIMESTAMPTZ,
    accepte_prestataire_le  TIMESTAMPTZ,
    signe_le                TIMESTAMPTZ,
    created_at              TIMESTAMPTZ NOT NULL DEFAULT now()
);

-- ----------------------------------------------------------------- DC-03 : avenant
CREATE TABLE avenant (
    id               VARCHAR(36) PRIMARY KEY,
    contrat_id       VARCHAR(36) NOT NULL REFERENCES contrat(id),
    numero           INTEGER NOT NULL,
    type             VARCHAR(20) NOT NULL,
    propose_par_id   VARCHAR(36) NOT NULL REFERENCES users(id),
    motif            TEXT NOT NULL,
    jalon_id         VARCHAR(36) REFERENCES jalon(id),
    libelle          VARCHAR(200),
    montant_fcfa     BIGINT,
    duree_jours      INTEGER,
    nouveau_delai    VARCHAR(80),
    statut           VARCHAR(20) NOT NULL,
    contenu          TEXT,
    decide_par_id    VARCHAR(36) REFERENCES users(id),
    decide_le        TIMESTAMPTZ,
    motif_refus      TEXT,
    nouveau_jalon_id VARCHAR(36) REFERENCES jalon(id),
    created_at       TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE (contrat_id, numero)
);
CREATE INDEX idx_avenant_contrat ON avenant(contrat_id);

-- ----------------------------------------------------------------- DC-04 : proces-verbaux
CREATE TABLE proces_verbal (
    id                     VARCHAR(36) PRIMARY KEY,
    numero                 VARCHAR(30) NOT NULL UNIQUE,
    type                   VARCHAR(20) NOT NULL,
    escrow_transaction_id  VARCHAR(36) NOT NULL REFERENCES escrow_transaction(id),
    jalon_id               VARCHAR(36) REFERENCES jalon(id),
    decision               VARCHAR(30) NOT NULL,
    motif                  TEXT,
    reserves               TEXT,
    delai_levee_jours      INTEGER,
    reserves_levees_le     TIMESTAMPTZ,
    auteur_id              VARCHAR(36) REFERENCES users(id),
    automatique            BOOLEAN NOT NULL DEFAULT FALSE,
    contenu                TEXT NOT NULL,
    created_at             TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX idx_pv_chantier ON proces_verbal(escrow_transaction_id);

CREATE SEQUENCE numero_document_seq START 1;
