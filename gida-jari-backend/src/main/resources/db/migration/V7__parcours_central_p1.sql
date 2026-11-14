-- Gida Jari - V7 : corrections P1 du test pilote (dossier de mise a jour du 11/11/2026)
-- Projet decrit sans etape (RG-11), devis en etapes (RG-14 a RG-18), depot par etape et mode
-- demonstration (RG-21 a RG-24), reclamation par etape (RG-28 a RG-30), notifications qui
-- ouvrent le bon ecran (RG-35), materiaux (RG-36), ingenieur rattache au chantier (D-07).

-- ----------------------------------------------------------------- Projet (RG-11, RG-12)
ALTER TABLE projet ADD COLUMN ville VARCHAR(120);
ALTER TABLE projet ADD COLUMN quartier VARCHAR(120);
ALTER TABLE projet ADD COLUMN delai_souhaite VARCHAR(80);
ALTER TABLE projet ADD COLUMN photos TEXT;
ALTER TABLE projet ADD COLUMN statut VARCHAR(30) NOT NULL DEFAULT 'BROUILLON';
ALTER TABLE projet ADD COLUMN modifie_le TIMESTAMPTZ;
UPDATE projet SET statut = 'PUBLIE' WHERE publie = TRUE;
UPDATE projet SET statut = 'PRESTATAIRE_CHOISI'
 WHERE id IN (SELECT projet_id FROM escrow_transaction);

-- ----------------------------------------------------------------- Devis (RG-14 a RG-18)
CREATE TABLE devis (
    id                       VARCHAR(36) PRIMARY KEY,
    projet_id                VARCHAR(36) NOT NULL REFERENCES projet(id),
    prestataire_id           VARCHAR(36) NOT NULL REFERENCES users(id),
    statut                   VARCHAR(30) NOT NULL,
    version                  INTEGER NOT NULL DEFAULT 1,
    montant_total_fcfa       BIGINT NOT NULL,
    delai                    VARCHAR(80) NOT NULL,
    compris                  TEXT,
    non_compris              TEXT,
    message                  TEXT,
    valide_jusqu_au          TIMESTAMPTZ NOT NULL,
    cle_envoi                VARCHAR(80) UNIQUE,
    vu_le                    TIMESTAMPTZ,
    accepte_le               TIMESTAMPTZ,
    echeance_confirmation    TIMESTAMPTZ,
    confirme_le              TIMESTAMPTZ,
    escrow_transaction_id    VARCHAR(36),
    created_at               TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at               TIMESTAMPTZ
);
CREATE INDEX idx_devis_projet ON devis(projet_id);
CREATE INDEX idx_devis_prestataire ON devis(prestataire_id);
CREATE INDEX idx_devis_statut ON devis(statut);

CREATE TABLE devis_etape (
    id            VARCHAR(36) PRIMARY KEY,
    devis_id      VARCHAR(36) NOT NULL REFERENCES devis(id) ON DELETE CASCADE,
    ordre         INTEGER NOT NULL,
    libelle       VARCHAR(200) NOT NULL,
    montant_fcfa  BIGINT NOT NULL,
    duree_jours   INTEGER
);
CREATE INDEX idx_devis_etape_devis ON devis_etape(devis_id);

-- ----------------------------------------------------------------- Propositions d'etudes (RG-19, RG-20)
ALTER TABLE proposition_etude ADD COLUMN cle_envoi VARCHAR(80) UNIQUE;
ALTER TABLE proposition_etude ADD COLUMN delai VARCHAR(80);
ALTER TABLE proposition_etude ADD COLUMN decide_le TIMESTAMPTZ;
ALTER TABLE phase_etude ADD COLUMN duree_jours INTEGER;

-- ----------------------------------------------------------------- Chantier et argent (RG-21 a RG-24, D-07, RG-09)
ALTER TABLE escrow_transaction ADD COLUMN devis_id VARCHAR(36) REFERENCES devis(id);
ALTER TABLE escrow_transaction ADD COLUMN ingenieur_suivi_id VARCHAR(36) REFERENCES users(id);
ALTER TABLE escrow_transaction ADD COLUMN delai VARCHAR(80);
ALTER TABLE escrow_transaction ADD COLUMN montant_rembourse_fcfa BIGINT NOT NULL DEFAULT 0;

ALTER TABLE escrow_milestone ADD COLUMN depose BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE escrow_milestone ADD COLUMN depose_le TIMESTAMPTZ;
ALTER TABLE escrow_milestone ADD COLUMN depot_simule BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE escrow_milestone ADD COLUMN versement_en_attente BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE escrow_milestone ADD COLUMN rembourse_fcfa BIGINT NOT NULL DEFAULT 0;
-- Les sequestres deja alimentes (ancien paiement global) ont toutes leurs etapes deposees.
UPDATE escrow_milestone SET depose = TRUE, depose_le = now()
 WHERE escrow_transaction_id IN (SELECT id FROM escrow_transaction
                                  WHERE statut NOT IN ('DRAFT', 'PENDING_PAYMENT'));

ALTER TABLE jalon ADD COLUMN statut_avant_reclamation VARCHAR(20);
ALTER TABLE jalon ADD COLUMN duree_jours INTEGER;

-- Comptes de test du mode demonstration (D-04)
ALTER TABLE users ADD COLUMN compte_test BOOLEAN NOT NULL DEFAULT FALSE;

-- ----------------------------------------------------------------- Reclamations (RG-28 a RG-30)
CREATE TABLE reclamation (
    id                     VARCHAR(36) PRIMARY KEY,
    escrow_transaction_id  VARCHAR(36) NOT NULL REFERENCES escrow_transaction(id),
    jalon_id               VARCHAR(36) NOT NULL REFERENCES jalon(id),
    auteur_id              VARCHAR(36) NOT NULL REFERENCES users(id),
    motif                  TEXT NOT NULL,
    photos                 TEXT,
    statut                 VARCHAR(20) NOT NULL,
    decision               VARCHAR(20),
    decision_texte         TEXT,
    montant_prestataire_fcfa BIGINT,
    decide_par_id          VARCHAR(36) REFERENCES users(id),
    created_at             TIMESTAMPTZ NOT NULL DEFAULT now(),
    pris_en_charge_le      TIMESTAMPTZ,
    clos_le                TIMESTAMPTZ
);
CREATE INDEX idx_reclamation_escrow ON reclamation(escrow_transaction_id);
CREATE INDEX idx_reclamation_statut ON reclamation(statut);

-- ----------------------------------------------------------------- Notifications (RG-35) et materiaux (RG-36)
ALTER TABLE notification_log ADD COLUMN lien VARCHAR(200);
ALTER TABLE catalog_produit ADD COLUMN photo_url VARCHAR(300);

CREATE INDEX idx_conversation_projet ON conversation(projet_id);
