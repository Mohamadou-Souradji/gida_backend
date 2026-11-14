# API — corrections P1 du test pilote

Fiche pour la personne qui fait le front. Elle couvre les routes ajoutées ou modifiées par la
mise à jour du 11/11/2026 (dossier « GidaJari — Mise à jour après le test pilote »). Chaque route
cite la règle du dossier (RG-xx, D-xx). Toutes les routes demandent le jeton (`Authorization: Bearer …`),
sauf `/api/public/**`.

Le parcours complet est rejoué par `scripts/parcours_p1.py` (210 vérifications sur PostgreSQL).

## 1. Ce qui change pour les écrans existants

| Changement | À faire côté front |
|---|---|
| Un utilisateur renvoyé dans un objet (projet, devis, chantier, conversation…) n'a **plus `phone` ni `email`** (RG-34). | Mon compte : `GET /api/compte/moi` (inchangé). Numéros des parties d'un chantier : `GET /api/chantiers/{id}/contacts`. |
| `POST /api/clients/projets/{id}/engager` renvoie **409** (D-01). | Retirer le bouton « Engager ». Le client demande un devis puis l'accepte (§ 3). |
| Projet : nouveaux champs `statut`, `ville`, `quartier`, `delaiSouhaite`, `photos` (liste), `clientResume` (« Moussa I. »), `modifieLe`. `localisation` est calculé si absent. | Formulaire « Nouveau projet » sans étape ni montant (RG-11). |
| Conversation : `projet` n'est plus renvoyé ; à la place `projetId`, `projetTitre`, `participants` (id, nom, profileType, badges). | En-tête de la conversation : nom, rôle, projet (RG-32). |
| Message : nouveaux champs `expediteurNom`, `conversationId`. | Bulles à gauche / à droite avec le nom. |
| Preuve d'étape : `latitude` et `longitude` deviennent facultatives ; une étape renvoie `positionFournie`. | Si `false` : afficher « Position non fournie » (RG-25). |
| Notification : nouveau champ `lien` (ex. `/chantiers/{id}`, `/devis/{id}`, `/messagerie/{id}`). | Un appui sur la notification ouvre cet écran (RG-35). |
| Connexion refusée : message « Numéro ou mot de passe incorrect. » (RG-03). | Afficher `message` tel quel. |
| Propositions d'études : statuts en plus `REMPLACEE`, `RETIREE`. | — |

Erreurs : même format qu'avant, `{ "erreur": "ETAT_INVALIDE", "message": "…" }`. Le `message` est
une phrase prête à afficher. 400 = saisie, 403 = pas le droit, 404 = introuvable, 409 = pas possible
dans l'état actuel.

## 2. Configuration (démarrage de l'appli)

`GET /api/public/configuration` (sans jeton)

```json
{ "modeDemonstration": true, "bandeau": "Démonstration : aucun argent réel n'est déposé ni versé.",
  "paiementActif": false, "validiteDevisJours": 30, "delaiConfirmationHeures": 48,
  "delaiMediationHeures": 72, "photosProjetMax": 6 }
```

- `modeDemonstration` : afficher `bandeau` sur tous les écrans d'argent (RG-23).
- `paiementActif = false` : afficher « Paiement bientôt disponible », jamais « Payer par Mobile Money ». Ne jamais préremplir de numéro (RG-24).

## 3. Projet (client) — RG-11, RG-12, RG-45

| Route | Rôle | Effet |
|---|---|---|
| `POST /api/clients/projets` | client | Crée en **Brouillon**. Corps : `titre`, `typeProjet`, `description`, `ville`, `quartier`, `delaiSouhaite`, `budgetEstimeFcfa` (facultatif), `photos` (0 à 6 URL renvoyées par `/api/files`). |
| `POST /api/clients/projets/{id}/publier` | client | Brouillon → **Publié**. |
| `PUT /api/clients/projets/{id}` | client | Bouton « Modifier » : mêmes champs, tous facultatifs. 409 dès qu'un devis est accepté. Les prestataires qui ont répondu sont prévenus. |
| `POST /api/clients/projets/{id}/retirer` | client | → **Retiré** (avant tout chantier ; confirmer à l'écran). |
| `POST /api/clients/projets/{id}/demander-devis` | client | `{ "prestataireId", "message"? }` depuis une fiche. 409 si le pro est indisponible. Renvoie la conversation (projet, deux personnes). |
| `GET /api/projets/ouverts?type=&zone=` | tous | Projets publiés, filtrés côté serveur. |
| `GET /api/projets/{id}` | tous | `{ projet, escrow }` ; `escrow` n'est rempli que pour les parties du chantier. |

Statuts du projet : `BROUILLON`, `PUBLIE`, `PRESTATAIRE_CHOISI`, `TERMINE`, `RETIRE`.

## 4. Devis — RG-14 à RG-18

### Côté artisan / entreprise BTP

| Route | Effet |
|---|---|
| `POST /api/devis` | « Répondre par un devis ». Corps : `projetId`, `etapes` [{`libelle`, `montantFcfa`, `dureeJours`}] (au moins une), `delai`, `compris`, `nonCompris`, `message`, `validiteJours` (30 par défaut), `cleEnvoi`. Le **total est calculé par le serveur**. Un nouveau devis du même prestataire remplace l'ancien (`version` + 1, l'ancien passe `REMPLACE`). |
| `GET /api/devis/mes-devis` | Mes devis, tous statuts. |
| `POST /api/devis/{id}/retirer` | Avant acceptation. |
| `POST /api/devis/{id}/confirmer` | Le client a accepté : je confirme → **le chantier est créé** avec les étapes et montants du devis, la conversation s'ouvre, les autres devis passent `NON_RETENU`. Renvoie le devis (`escrowTransactionId` = id du chantier). |
| `POST /api/devis/{id}/refuser-acceptation` | Je ne peux finalement pas : le client est prévenu. |

`cleEnvoi` (RG-20) : générer un identifiant (UUID) **à l'ouverture du formulaire** et le renvoyer à
chaque appui. Un second envoi avec la même clé renvoie le même devis, sans doublon. Désactiver
le bouton jusqu'à la réponse.

### Côté client

| Route | Effet |
|---|---|
| `GET /api/devis/projet/{projetId}` | « Devis reçus », côte à côte (RG-16). Passe les devis `ENVOYE` à `VU` (le prestataire est prévenu). |
| `GET /api/devis/{id}` | Détail = **récapitulatif avant « Accepter ce devis »** (RG-17). |
| `POST /api/devis/{id}/accepter` | → `ACCEPTE_EN_ATTENTE` ; le prestataire a 48 h. Un seul devis accepté à la fois. |
| `POST /api/devis/{id}/annuler-acceptation` | Revenir en arrière tant que le prestataire n'a pas confirmé. |
| `POST /api/devis/{id}/refuser` | → `NON_RETENU`, message poli au prestataire. |

Réponse « vue » d'un devis :

```json
{ "devis": { "id", "statut", "version", "montantTotalFcfa", "delai", "compris", "nonCompris", "message",
             "valideJusquAu", "echeanceConfirmation", "projetId", "projetTitre", "prestataireId",
             "nombreEtapes", "etapes": [{ "ordre", "libelle", "montantFcfa", "dureeJours" }] },
  "prestataire": { "id", "nom", "profileType", "badges": ["TELEPHONE_VERIFIE", "IDENTITE_VERIFIEE"] },
  "libelleNote": "Nouveau sur Gida Jari", "noteMoyenne": null, "nombreAvis": 0,
  "commissionFcfa": 290000, "montantNetPrestataireFcfa": 14210000, "conversationId": null }
```

`conversationId` est `null` tant que personne n'a écrit : le bouton « Écrire » appelle alors
`POST /api/messagerie/conversations` (§ 7).

Statuts : `ENVOYE` (Envoyé), `VU` (Vu), `ACCEPTE_EN_ATTENTE` (Accepté, en attente), `CONFIRME`,
`NON_RETENU`, `RETIRE`, `EXPIRE`, `REMPLACE` (à masquer). Sans confirmation en 48 h, le devis
revient à `VU` et le client est prévenu (tâche automatique toutes les 15 min).

## 5. Propositions d'études — RG-19, RG-20

| Route | Rôle | Effet |
|---|---|---|
| `POST /api/experts/propositions` | ingénieur | Corps : `projetId`, `titre`, `description`, `delai`, `cleEnvoi`, `phases` [{`libelle`, `description`, `montantFcfa`, `dureeJours`}]. Même `cleEnvoi` = même proposition. |
| `POST /api/experts/propositions/{id}/envoyer` | ingénieur | Un second appui ne renvoie rien de plus. Une ancienne proposition envoyée sur le même projet passe `REMPLACEE`. |
| `POST /api/experts/propositions/{id}/retirer` | ingénieur | Avant la réponse du client. |
| `GET /api/clients/propositions` | client | Avec `montantTotalFcfa`, `delai`, et `phases[].montantFcfa`. |
| `POST` (ou `PATCH`) `/api/clients/propositions/{id}/accepter` · `/refuser` | client | L'ingénieur est prévenu. |

Une proposition acceptée qui contient une phase « Suivi de chantier » rattache l'ingénieur au
chantier (D-07) : il le voit dans « Mes chantiers » et reçoit les preuves ; il ne valide pas.

## 6. Chantier, dépôt simulé, étapes — RG-21 à RG-27, RG-40

| Route | Effet |
|---|---|
| `GET /api/chantiers` | « Mes chantiers » : seulement ceux dont je suis client, prestataire ou ingénieur rattaché. |
| `GET /api/chantiers/{id}` | Détail (ci-dessous). |
| `GET /api/chantiers/{id}/contacts` | Téléphones des parties (RG-34). |
| `POST /api/chantiers/{id}/simuler-depot` | Client, mode démonstration : `{}` = étape suivante, `{ "toutesLesEtapes": true }` = tout le chantier. |
| `POST /api/missions/jalons/preuve` | Prestataire (inchangé) : `jalonId`, `photoUrl`, `latitude`?, `longitude`?. 409 tant que l'argent de l'étape n'est pas sécurisé. |
| `POST /api/clients/jalons/{id}/valider` · `/rejeter` | Client (inchangé). Rejeter = « Demander une correction », `motif` obligatoire. |

Détail d'un chantier :

```json
{ "id", "projetId", "projetTitre", "lieu", "client", "prestataire", "ingenieurSuivi",
  "monRole": "CLIENT | PRESTATAIRE | INGENIEUR_SUIVI",
  "statut": "EN_ATTENTE_DU_DEPOT | EN_COURS | EN_RECLAMATION | TERMINE | ANNULE",
  "delai", "montantTotalFcfa", "montantDeposeFcfa", "montantVerseFcfa", "montantRembourseFcfa", "montantADeposerFcfa",
  "etapes": [{ "id", "numero", "libelle", "montantFcfa", "dureeJours",
               "statut": "A_VENIR | ARGENT_SECURISE | PREUVE_ENVOYEE | CORRECTION_DEMANDEE | VALIDEE | VERSEE | EN_RECLAMATION | ANNULEE",
               "argentSecurise", "depotSimule", "commissionFcfa", "montantNetFcfa", "rembourseFcfa",
               "versementEnAttente", "preuvePhotoUrls", "latitude", "longitude", "commentaireClient",
               "soumisLe", "valideLe" }],
  "conversationId", "modeDemonstration", "bandeau", "simulationPossible", "paiementActif", "devisId", "createdAt" }
```

- Les compteurs ne comptent que l'argent réellement déposé ou simulé (RG-23) : afficher « Montant à déposer » (`montantADeposerFcfa`), jamais « Séquestre » ou « Fonds sécurisés » sur un montant non déposé.
- `simulationPossible` : afficher le bouton « Simuler le dépôt ».
- `versementEnAttente = true` : « Étape validée. Le versement partira dès que votre pièce d'identité sera validée » (RG-09) ; il part tout seul à la validation.
- Étapes en cartes empilées, bouton « Valider cette étape » sur `PREUVE_ENVOYEE` (RG-27).

## 7. Messagerie — RG-31 à RG-33

| Route | Effet |
|---|---|
| `POST /api/messagerie/conversations` | Bouton « Écrire » : `{ "destinataireId", "projetId"? }`. Renvoie la conversation (projet, deux personnes), créée si besoin, sans message. |
| `GET /api/messagerie/conversations/{id}` | Une conversation. |
| `GET /api/messagerie/conversations` · `…/{id}/messages` · `POST …/{id}/messages` · `POST /api/messagerie/messages` | Inchangés. `POST /messages` range désormais le message dans la conversation **du projet** indiqué. |

La conversation du chantier est créée automatiquement à la confirmation du devis (`conversationId` du chantier).

## 8. Réclamations — RG-28 à RG-30

| Route | Rôle | Effet |
|---|---|---|
| `POST /api/chantiers/{id}/reclamations` | client ou prestataire | `{ "etapeId", "motif", "photos"? }` — demander « Êtes-vous sûr ? » avant l'appel. Seule cette étape est suspendue. |
| `GET /api/chantiers/{id}/reclamations` | parties | Historique. |
| `GET /api/reclamations/{id}` | parties, admin | Détail. |
| `POST /api/reclamations/{id}/retirer` | auteur | Avant la décision. |
| `GET /api/admin/reclamations` | admin | En cours. |
| `POST /api/admin/reclamations/{id}/prendre-en-charge` | admin | Ouverte → En médiation. |
| `POST /api/admin/reclamations/{id}/decider` | super-admin, finances | `{ "decision": "VERSER | REMBOURSER | PARTAGER | REPRENDRE", "texte", "montantPrestataireFcfa" (partage) }`. |

Réponse : `{ reclamation, chantierTitre, auteurNom, jeSuisLAuteur, peutRetirer, encadre }`.
`encadre` contient les phrases de l'encadré RG-29, prêtes à afficher : `ceQuiSePasse`,
`ceQueVousPouvezFaire`, `quiDecide`, `delai`.

L'ancien `POST /api/escrow/{id}/litige` (qui gelait tout le chantier) reste en place mais ne doit
plus être utilisé par l'appli.

## 9. Trouver un prestataire — RG-44 à RG-46, RG-48

`GET /api/prestataires?type=&metier=&zone=&verifie=&noteMin=&disponible=&page=0&taille=20`

- `type` : `INGENIEUR_ARCHITECTE` (onglet Ingénieurs), `ENTREPRISE_BTP`, `ARTISAN` ; vide = tous.
- Réponse : `{ elements, page, taille, total, voirPlus }` ; chaque carte : `id`, `type`, `nom`, `metier`, `zone`, `disponible`, `badges`, `noteMoyenne`, `nombreAvis`, `libelleNote` (« Nouveau sur Gida Jari » ou « 4,6 · 12 avis »), `photoUrl`, `peutRecevoirDemande`, `raisonIndisponible`.
- `peutRecevoirDemande = false` : bouton « Demander un devis » grisé avec `raisonIndisponible`.

`GET /api/prestataires/{id}` : fiche publique `{ carte, presentation, tarifJournalierFcfa, effectif, vitrine, avis }`.

## 10. Matériaux — RG-36, RG-37

| Route | Effet |
|---|---|
| `GET /api/materiaux?q=&categorie=&zone=&disponible=&page=&taille=` | Client, artisan, entreprise, ingénieur, ONG. Produits « Visibles des acheteurs ». Chaque produit : `nom`, `categorie`, `unite`, `prixUnitaireFcfa`, `disponible` (sinon « En rupture »), `fournisseurId`, `fournisseurNom`, `zonesLivraison`, `fraisLivraisonFcfa`, `badges`. |
| `GET /api/materiaux/fournisseurs/{id}` | Fiche du fournisseur et ses produits. |
| `POST /api/materiaux/produits/{id}/demande-prix` | `{ "quantite", "lieu", "dateSouhaitee"? (AAAA-MM-JJ), "message"? }` → la demande part dans la messagerie, le fournisseur est prévenu ; renvoie la conversation. |

## 11. Administration

- `PATCH /api/admin/utilisateurs/{id}/compte-test?actif=true` (super-admin) : compte de test (D-04). Par défaut (`GJ_DEMO_TOUS_COMPTES=true`) tous les comptes peuvent simuler un dépôt pendant le pilote.
- `GET /api/admin/moi` renvoie la permission `RECLAMATIONS_DECIDER`.

## 12. Réglages (variables d'environnement)

| Variable | Défaut | Rôle |
|---|---|---|
| `GJ_DEMO_MODE` | `true` | Mode démonstration (bandeau, dépôts simulés). `false` en production. |
| `GJ_DEMO_TOUS_COMPTES` | `true` | Tous les comptes peuvent simuler ; `false` = comptes de test seulement. |
| `gida-jari.devis.validite-jours` | 30 | Validité d'un devis. |
| `gida-jari.devis.delai-confirmation-heures` | 48 | Délai de confirmation du prestataire (à confirmer, RG-17). |
| `gida-jari.reclamation.delai-mediation-heures` | 72 | Délai affiché aux parties. |

## 13. Points restant à décider (non codés)

- **Auto-validation à 48 h** d'une preuve sans réponse du client : toujours active (ancienne règle). RG-26 prévoit plutôt des rappels à J+2 et J+4 puis un contact à J+7. À trancher en réunion.
- Notification « Nouveau projet près de vous » (RG-13) : demande une correspondance entre type de travaux et métiers, à définir.
- Taux de commission : 2 % (Standard) en attendant la décision D-03.
- Avis de l'ingénieur rattaché sur chaque preuve (D-07) : il reçoit la preuve, mais le champ « avis » n'existe pas encore.
