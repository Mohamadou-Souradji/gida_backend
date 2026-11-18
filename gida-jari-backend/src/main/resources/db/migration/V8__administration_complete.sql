-- Gida Jari - V8 : l'administration a la main sur tous les comptes et tout le contenu.
-- Suspension motivee d'un compte, avis masques par la moderation.

ALTER TABLE users ADD COLUMN motif_suspension TEXT;
ALTER TABLE users ADD COLUMN suspendu_le TIMESTAMPTZ;

ALTER TABLE notation ADD COLUMN masque BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE notation ADD COLUMN motif_masquage TEXT;

CREATE INDEX IF NOT EXISTS idx_admin_action_cible ON admin_action_log(cible_id);
