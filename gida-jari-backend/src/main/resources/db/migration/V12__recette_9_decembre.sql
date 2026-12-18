-- Gida Jari - V12 : corrections du rapport de tests du 9 decembre 2026
-- A13 : le nom de la personne qui a cree le compte d'une entreprise, d'un fournisseur ou d'une ONG
-- est garde a cote de la raison sociale (« Hamed & frere », responsable « Hamed N diaye »).
ALTER TABLE users ADD COLUMN nom_responsable VARCHAR(120);
UPDATE users u SET nom_responsable = e.nom_commercial FROM entreprise_btp e WHERE e.id = u.id AND u.nom_responsable IS NULL;
UPDATE users u SET nom_responsable = f.nom_boutique FROM fournisseur_materiaux f WHERE f.id = u.id AND u.nom_responsable IS NULL;
UPDATE users u SET nom_responsable = o.raison_sociale FROM ong_institution o WHERE o.id = u.id AND u.nom_responsable IS NULL;
