# API — plan de mise à niveau, version 0.9 (lots A et B)

Fiche pour le web (Angular) et le mobile (Flutter). Elle couvre les routes ajoutées ou modifiées
pour le « Plan de mise à niveau de la plateforme » du 7 décembre 2026. Chaque route cite la tâche
(DV-04, DC-01…) et la règle (R-xx) du plan. Toutes les routes demandent le jeton, sauf `/api/public/**`.

Le parcours complet est rejoué par `scripts/parcours_plan09.py` (148 vérifications sur PostgreSQL),
en plus de `parcours_p1.py` (215) et `parcours_admin.py` (105).

Migration : `V9__plan_09_devis_contrats.sql` (appliquée seule au démarrage par Flyway).

## 1. Ce qui change pour les écrans existants

| Changement | À faire côté écran |
|---|---|
| **Projet : `delaiSouhaite` obligatoire** (PJ-01). | Champ « Délai souhaité » obligatoire. Plus aucune étape ni montant dans « Nouveau projet » (R-02). |
| **Aucun dépôt avant la signature du contrat** (DC-01, R-01). `simuler-depot` renvoie 409 tant que le contrat est `A_SIGNER`. | Afficher « Le dépôt s'ouvre quand le contrat est accepté par les deux parties ». |
| **Avance de démarrage** : le chantier peut avoir une étape `numero: 0`, `avance: true`. | L'afficher à part (« Avance de démarrage »), pas comme une étape à prouver. |
| Chaque étape a `avanceRembourseeFcfa` et `aDeposerFcfa`. | Afficher « à déposer » = montant de l'étape − part d'avance (R-10). |
| Chantier : nouveaux champs `contratId`, `contratStatut`, `avanceFcfa`, `avancementPct`, `gardeDesFonds`, `receptionneLe`. | Barre d'avancement (CH-02) ; texte `gardeDesFonds` sous les montants (PA-02). |
| Notifications reformulées selon l'annexe C7 (« Nouveau devis », « Devis accepté : confirmez », « Contrat à signer », « Argent déposé », « Étape à valider », « Étape payée »…). La notification « Chantier confirmé » est remplacée par « Contrat à signer » (R-19). | Rien : `lien` ouvre toujours le bon écran. |
| `GET /api/compte/moi` renvoie `cgVersionCourante` et `cgAAccepter`. | Si `cgAAccepter`, bandeau « Lisez et acceptez les conditions générales ». |
| Inscription : champ facultatif `cgVersionAcceptee` dans `POST /api/auth/register`. | Case à cocher obligatoire « J'accepte les conditions générales (version x) ». |

## 2. Listes de valeurs — AN-04, PJ-04 (annexe C3, C3 bis)

`GET /api/public/listes` (sans jeton)

```json
{ "corpsDeMetier": [{ "code": "CARRELAGE", "fr": "Carrelage", "ha": "Mai aikin tayil" }, …, { "code": "AUTRE", … }],
  "typesProjet": […], "specialitesEntreprise": […], "categoriesFournisseur": […],
  "produitsTypes": […], "secteursOng": […], "operateurs": […], "langues": […] }
```

Ordre alphabétique français déjà appliqué (R-17), « Autre » toujours en dernier. Aucune liste en
dur dans l'écran. Pour les métiers, la valeur enregistrée dans le profil est le libellé `fr`
(compatible avec les profils existants) ; le type de projet enregistre le `code`.
Les libellés haoussa sont **à faire relire** (LG-01).

## 3. Avance dans le devis — DV-04 (R-07, R-08, R-10)

| Route | Effet |
|---|---|
| `GET /api/devis/mon-plafond-avance` (artisan, entreprise) | `{ plafondPct, niveau, explication }` : 0 (identité non vérifiée), 20 (identité vérifiée), 25 (documents professionnels vérifiés), 30 (au moins 2 chantiers terminés et note ≥ 4). |
| `POST /api/devis` | Deux champs en plus : `avanceMateriauxFcfa`, `avanceMainOeuvreFcfa` (0 par défaut). **400** si la somme dépasse le plafond, avec un message prêt à afficher. |

Le devis renvoie `avanceFcfa`, `avanceMateriauxFcfa`, `avanceMainOeuvreFcfa`, `plafondAvancePct`.
La vue client (`GET /api/devis/{id}`, `GET /api/devis/projet/{id}`) ajoute :

```json
"avance": { "avanceFcfa": 2000000, "materiauxFcfa": 1500000, "mainOeuvreFcfa": 500000, "plafondPct": 20,
            "pourcentage": 20.0,
            "etapes": [{ "ordre": 1, "libelle": "Fondations", "montantFcfa": 2500000,
                         "avanceRembourseeFcfa": 500000, "aDeposerFcfa": 2000000, "avanceRestanteFcfa": 1500000 }, …] }
```

Calcul (R-10) : part remboursée = avance × montant de l'étape ÷ total des étapes, la dernière étape
prend le reste ; l'avance restante finit à 0. C'est l'exemple chiffré du plan (10 000 000 FCFA, 20 %).

Au chantier : l'avance devient l'étape 0. Elle est déposée **avec l'étape 1** (« Simuler le dépôt
de l'étape suivante ») et versée aussitôt au prestataire (sans preuve). Le client dépose ensuite,
pour chaque étape, le montant moins la part d'avance : au total, il paie exactement le prix du contrat.

Pas encore fait (version alpha, PA-03) : preuve du démarrage dans le délai, gel en cas de retard,
paiement de la part matériaux au fournisseur, solde retenu (R-11).

## 4. Conditions générales — DC-07 (R-20)

| Route | Effet |
|---|---|
| `GET /api/public/conditions-generales` | Version en vigueur : `{ version, titre, contenu, resume, enVigueurLe }`. |
| `GET /api/public/conditions-generales/{version}` | Une version précise (celle d'un contrat). |
| `POST /api/compte/conditions-generales/accepter` `{ "version": "1.0" }` | 409 si une version plus récente est en vigueur. |

La version 1.0 est créée au premier démarrage (texte dans `resources/conditions-generales/v1.0.md`).
**Projet à faire valider par un juriste** (FD-02). Une nouvelle version = une nouvelle ligne en base.

## 5. Contrat — DC-01 (CT-01, CT-02)

Généré **automatiquement à la confirmation du devis** par le prestataire. CT-02 « Contrat de travaux
simplifié » pour un artisan, CT-01 « Contrat de travaux par étapes » pour une entreprise.

| Route | Rôle | Effet |
|---|---|---|
| `GET /api/chantiers/{id}/documents` | parties | `{ contrat, avenants, procesVerbaux, receptionPossible, avenantPossible, monRole }`. |
| `GET /api/contrats/{id}` | parties | `{ contrat, contenu, empreinte, avenants, monRole }`. |
| `POST /api/contrats/{id}/accepter` | client, prestataire | 409 si les conditions générales en vigueur ne sont pas acceptées. À la 2e acceptation : `SIGNE`, dépôt ouvert. |
| `GET /api/admin/contrats/{id}` | administration | Lecture journalisée. |

`contrat` (résumé) : `id, numero (GJ-C-2026-000001), type, titre, statut (A_SIGNER | SIGNE | ANNULE),
accepteClientLe, acceptePrestataireLe, signeLe, jAiAccepte, jePeuxAccepter, cgVersion`.

`contenu` est figé à la génération (avec son empreinte SHA-256) : `client`, `prestataire` (nom, profil,
téléphone, niveau de vérification, RCCM/NIF pour une entreprise), `objet`, `etapes` (montant, durée,
preuve attendue, avance remboursée, à déposer), `prixTotalFcfa`, `delai`, `compris`, `nonCompris`,
`avance`, `commission`, `clauses` [{ titre, texte }], `garde`, `demonstration`.

Signature par code SMS (DC-02) : version alpha. En 0.9, chaque partie accepte par un bouton ; date
et heure archivées.

## 6. Avenant — DC-03 (CT-08, R-12)

| Route | Rôle | Effet |
|---|---|---|
| `POST /api/contrats/{id}/avenants` | client ou prestataire | `{ type, motif, … }` après la signature, un seul en attente à la fois. |
| `POST /api/avenants/{id}/accepter` | l'autre partie | Applique le changement au chantier. |
| `POST /api/avenants/{id}/refuser` `{ "motif"? }` | l'autre partie | Le contrat reste inchangé. |
| `POST /api/avenants/{id}/retirer` | l'auteur | Avant la réponse. |

Types : `AJOUT_ETAPE` (`libelle`, `montantFcfa`, `dureeJours`) → nouvelle étape à financer avant
exécution ; `MODIF_ETAPE` (`etapeId` + `libelle`/`montantFcfa`/`dureeJours`) → seulement une étape
pas encore financée ; `DELAI` (`nouveauDelai`).

## 7. Procès-verbaux et réception — DC-04 (CT-10, CT-11)

- **Constat d'étape** : créé tout seul à chaque validation (y compris automatique) et à chaque
  demande de correction : étape, photos, position, décision, motif, décideur.
- **Réception** : `POST /api/chantiers/{id}/reception` (client) `{ "reserves": ["…"], "delaiLeveeJours": 15 }`,
  possible quand toutes les étapes sont validées. Sans réserves : corps vide.
- `POST /api/proces-verbaux/{id}/lever-reserves` (client).
- `GET /api/proces-verbaux/{id}` (parties) : `{ numero, type, titre, decision, motif, reserves,
  delaiLeveeJours, reservesLeveesLe, automatique, etapeNumero, contenu, jePeuxLeverReserves }`.

## 8. Réglages

| Variable | Défaut | Rôle |
|---|---|---|
| `GJ_AVANCE_IDENTITE_PCT` / `_DOCUMENTS_PCT` / `_CONFIRME_PCT` | 20 / 25 / 30 | Plafonds R-07. |
| `GJ_AVANCE_CONFIRME_CHANTIERS` / `_CONFIRME_NOTE` | 2 / 4.0 | Définition de « professionnel confirmé » (à confirmer par le fondateur). |
| `GJ_AVANCE_DELAI_DEMARRAGE_J` | 7 | Délai de démarrage inscrit au contrat (**décision du fondateur en attente**). |

## 9. Points à trancher (non codés)

- Délai de démarrage après l'avance (7 jours par défaut, réglable).
- Définition chiffrée de « professionnel confirmé » (2 chantiers, note ≥ 4 par défaut).
- Validation automatique à 48 h : toujours active, et écrite dans le contrat ; le plan la soumet à l'avis juridique.
- Avance minimale : le plan dit « entre 20 et 30 % » ; le code accepte aussi un devis sans avance (0).

---

# Lot C — accueil, jauge, tableau de bord, mots simples (AP-01 à AP-08)

Migration : `V10__plan_09_accueil.sql` (photo, quartier, ville, pays de résidence, premier accès).
Les comptes existants sont marqués « accueil déjà vu ». Vérifié par `scripts/parcours_accueil.py` (42 vérifications).

| Route | Effet |
|---|---|
| `GET /api/compte/accueil` | `{ prenom, profil, espace, premierAcces, jauge, premiersPas, actions, aFaire }` |
| `POST /api/compte/accueil/vu` | 204 : la bienvenue ne revient plus (AP-01). |
| `PATCH /api/compte/profil-commun` | `{ photoUrl?, ville?, quartier?, paysResidence? }` → renvoie le compte (AP-04). |

- `jauge` (AP-02, annexe C5) : `{ pourcentage, palier (20/40/60/80/100), astuce, complet, elements[{ libelle, poids, fait, lien }] }`.
  Compte activé 20 %, nom + téléphone + quartier + ville 20 %, photo ou logo 10 %, pièce d'identité
  vérifiée 20 %, partie métier 30 % (répartie selon le profil). L'astuce est celle du palier atteint.
- `premiersPas` (AP-01) : 3 à 5 actions `{ libelle, lien, fait }`, cochées toutes seules.
- `actions` (AP-03, annexe C6) : les 3 actions du profil `{ libelle, icone, lien, compteur }`
  (client : Publier un projet, Devis reçus, Mes chantiers…).
- `aFaire` : ce qui attend la personne `{ texte, lien, niveau: urgent | normal | info }` (contrat à
  accepter, avenant, étape à valider ou à prouver, devis à confirmer, stock bas, candidatures…).
- `GET /api/compte/moi` ajoute `photoUrl, ville, quartier, paysResidence, espace, profilCompletPct`.
- « Trouver un prestataire » : à disponibilité égale, **un profil complet passe devant** ; la carte
  renvoie la photo de profil.
- Notifications reformulées (C7) : « Réclamation sur une étape … Répondez sous 48 h », « Décision rendue ».

---

# Lot D — connexion, messagerie, vérification, cloisonnement, haoussa

Migration : `V11__plan_09_securite.sql`. Vérifié par `scripts/parcours_cloisonnement.py`
(88 vérifications, à lancer après `parcours_plan09.py`).

## AC-03 — code de connexion

- Code valable **5 minutes** ; **3 essais** ; après 3 codes faux, le numéro est **bloqué 15 minutes**
  (ni vérification ni nouveau code) ; **au plus 3 demandes par heure** et par numéro ; un nouveau
  code au plus tôt **60 secondes** après le précédent. Réponses 409 avec un message prêt à afficher.
- Correction d'un défaut existant : les essais faux n'étaient pas enregistrés (la transaction de
  l'appel les annulait). La vérification a maintenant sa propre transaction.
- Réglages : `GJ_OTP_TENTATIVES` (3), `GJ_OTP_BLOCAGE_MIN` (15), `GJ_OTP_DEMANDES_HEURE` (3), `GJ_OTP_DELAI_RENVOI_S` (60).

## VC-02 — supprimer ou remplacer un document de vérification

| Route | Effet |
|---|---|
| `DELETE /api/kyc/soumissions/{id}` | Par son auteur, tant qu'il est en attente : la soumission et le fichier sont effacés (204). |
| `PUT /api/kyc/soumissions/{id}` `{ typeDocument?, documentUrl }` | Remplace le fichier (l'ancien est effacé). |

## SE-01 — cloisonnement : résultat du test

Testé par l'API avec un client sans lien et l'entreprise écartée : projets en brouillon, devis,
chantiers, contacts, documents, contrats, procès-verbaux, avenants, réclamations, conversations,
messages, documents de vérification, administration ; lecture **et** écriture. **Tout est refusé (403/401).**
Les fiches publiques et les projets ouverts ne contiennent aucun numéro de téléphone (R-16).

**Point ouvert** : les fichiers envoyés (`/files/…`) sont publics. Leur nom est aléatoire et
introuvable sans le lien, mais une pièce d'identité reste lisible par quiconque obtient ce lien.
À faire avant d'ouvrir à de vrais utilisateurs (avec SE-02 et SE-04) : ranger les pièces
d'identité dans un dossier privé, servi seulement à leur auteur et à l'équipe de vérification.
