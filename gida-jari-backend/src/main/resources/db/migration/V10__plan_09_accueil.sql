-- Gida Jari - V10 : plan de mise a niveau 0.9, lot C (accueil et profil)
-- AP-01 premier acces ; AP-02 jauge de completion (annexe C5) : photo ou logo, quartier et ville,
-- pays de residence (client de la diaspora) ; AP-04 photo de profil.
ALTER TABLE users ADD COLUMN photo_url VARCHAR(300);
ALTER TABLE users ADD COLUMN ville VARCHAR(120);
ALTER TABLE users ADD COLUMN quartier VARCHAR(120);
ALTER TABLE users ADD COLUMN pays_residence VARCHAR(80);
ALTER TABLE users ADD COLUMN accueil_vu_le TIMESTAMPTZ;
-- Les comptes deja crees ont deja vu l'application : pas d'ecran de bienvenue pour eux.
UPDATE users SET accueil_vu_le = now();
