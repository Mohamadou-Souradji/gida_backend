# API — back-office « la main sur tout »

L'équipe voit **qui** sont les utilisateurs et **ce qu'ils font**, et peut agir sur les comptes et sur
tout le contenu. Toutes les routes sont sous `/api/admin` et demandent un jeton d'un membre de
l'équipe. Chaque action est **motivée, journalisée** (`GET /api/admin/journal`) et, quand elle touche
quelqu'un, **notifiée** à la personne.

Testé par `scripts/parcours_admin.py` (83 vérifications, à lancer après `parcours_p1.py`).

## Qui peut faire quoi

| Rôle | Peut |
|---|---|
| Tous les membres (y compris Lecteur) | Tout voir : utilisateurs, fiches, projets, devis, propositions, chantiers, avis, produits, appels d'offres. Envoyer un message à un utilisateur. |
| Super-admin | Tout : suspendre / réactiver, corriger un profil, mot de passe temporaire, retirer ou corriger du contenu, masquer avis et produits. |
| Opérateur KYC | Changer le niveau de vérification. |
| Gestionnaire finances | Annuler un chantier sans dépôt, lire une conversation (médiation), décider les réclamations. |

`GET /api/admin/moi` renvoie les permissions à utiliser pour afficher les boutons :
`COMPTES_GERER`, `CONTENU_MODERER`, `VERIFICATION_MODIFIER`, `CHANTIERS_ANNULER`,
`CONVERSATIONS_LIRE`, `RECLAMATIONS_DECIDER`, `KYC_DECIDER`, `LITIGES_TRANCHER`,
`FINANCES_EXPORTER`, `EQUIPE_GERER`.

## Utilisateurs

`GET /api/admin/utilisateurs?q=&profil=&niveau=&actif=&page=0&taille=20`

- `q` : nom, numéro (même sans +227), email, métier, zone.
- `profil` : `CLIENT_PARTICULIER`, `ARTISAN`, `ENTREPRISE_BTP`, `INGENIEUR_ARCHITECTE`, `FOURNISSEUR_MATERIAUX`, `ONG_INSTITUTION`. Les cartes « nombre de clients » du tableau de bord ouvrent cette liste filtrée.
- `actif=false` : comptes suspendus.
- Chaque ligne : `nom`, `phone`, `email`, `profileType`, `kycLevel`, `badges`, `actif`, `compteTest`, `adminRole`, `metier`, `zone`, `inscritLe`, et l'activité : `projets`, `devis`, `chantiers`, `soldeFcfa`, `noteMoyenne`, `nombreAvis`.

`GET /api/admin/utilisateurs/{id}` : fiche complète.

`resume`, `profil` (tous les champs du profil), `motifSuspension`, `suspenduLe`, `argent`
(`soldeFcfa`, `recuFcfa`, `payeFcfa`, `retireFcfa`), `projets`, `devis`, `propositions`, `chantiers`,
`reclamations`, `documents` (pièces de vérification), `avisRecus`, `avisDonnes`, `produits`,
`appelsOffres`, `retraits`, `vitrine`, `conversations` (avec qui, combien de messages), `historiqueAdmin`
(ce que l'équipe a fait sur ce compte).

| Action | Route | Corps |
|---|---|---|
| Suspendre / réactiver | `PATCH /utilisateurs/{id}/statut` | `{ "actif": false, "motif": "…" }` (motif obligatoire pour suspendre). La personne est déconnectée tout de suite. Un membre de l'équipe ne peut pas être suspendu (le retirer d'abord de l'équipe). |
| Corriger le profil | `PATCH /utilisateurs/{id}/profil` | `{ "champs": { "zoneIntervention": "Niamey, Kollo" } }` — clés selon le profil : `nom`, `prenom`, `adresse`, `email`, `languePreferee`, `corpsDeMetier`, `zoneIntervention`, `tarifJournalierFcfa`, `nomCommercial`, `nif`, `rccm`, `domaineActivite`, `effectif`, `specialite`, `numeroOrdre`, `agrementMinisteriel`, `nomBoutique`, `categories`, `zonesLivraison`, `fraisLivraisonFcfa`, `raisonSociale`, `nifOuRccm`, `typeOrganisation`, `statutLegal`, `oddCible`. |
| Niveau de vérification | `PATCH /utilisateurs/{id}/verification` | `{ "niveau": "NIVEAU_3_PIECE_IDENTITE", "motif": "…" }` |
| Mot de passe temporaire | `POST /utilisateurs/{id}/mot-de-passe-temporaire` | — Réponse : `motDePasseTemporaire`, affiché **une seule fois** ; l'admin le transmet à la personne. |
| Message de l'équipe | `POST /utilisateurs/{id}/message` | `{ "titre", "message" }` → notification. |
| Compte de test | `PATCH /utilisateurs/{id}/compte-test?actif=true` | — |

## Vérifications : historique et qui a décidé

`GET /api/admin/kyc/historique?statut=&profil=&traitePar=&q=&page=0&taille=20`

- Tous les documents : `EN_ATTENTE`, `APPROUVE`, `REJETE`, et `DECISION_EQUIPE` (niveau changé directement par l'équipe depuis la fiche d'un utilisateur).
- Chaque ligne : `utilisateur`, `profileType`, `typeDocument`, `documentUrl`, `niveauVise`, `statut`, `commentaire`, `soumisLe`, `traiteLe`, **`traitePar`** (le membre de l'équipe) et **`traiteParRole`**.
- `parStatut` : compteurs ; `parMembre` : combien chaque membre a validé, refusé ou décidé directement.
- `traitePar=<id du membre>` : toutes les décisions d'un membre. `profil` : par profil d'utilisateur.
- La fiche utilisateur (`documents`) renvoie les mêmes lignes.
- Quand un utilisateur envoie un document, les super-admins et opérateurs KYC reçoivent la notification « Document à vérifier » (lien `/admin/kyc`).
- `GET /api/admin/kyc/en-attente`, `approuver`, `rejeter` : inchangés.

## Contenu

| Quoi | Lister | Agir |
|---|---|---|
| Projets | `GET /projets?q=&etat=` (`etat` : `BROUILLON`, `PUBLIE`, `ATTENTE_PAIEMENT`, `EN_COURS`, `LITIGE`, `TERMINE`, `RETIRE`) · `GET /projets/{id}` | `PUT /projets/{id}` (mêmes champs que « Modifier » côté client) · `POST /projets/{id}/retirer` `{motif}` · `POST /projets/{id}/remettre-en-ligne` |
| Devis | `GET /devis?q=&statut=` · `GET /devis/{id}` | `POST /devis/{id}/retirer` `{motif}` (devis encore actif) |
| Propositions d'études | `GET /propositions?q=&statut=` | `POST /propositions/{id}/retirer` `{motif}` |
| Chantiers | `GET /chantiers?q=` · `GET /transactions…` (inchangé) | `POST /chantiers/{id}/annuler` `{motif}` : seulement **avant tout dépôt** ; après, passer par une réclamation. Le projet revient « Publié ». |
| Réclamations | `GET /reclamations` | `prendre-en-charge`, `decider` (voir API_P1.md) |
| Avis | `GET /avis?masques=` | `PATCH /avis/{id}/visibilite` `{ "visible": false, "motif" }` → la note du professionnel est recalculée. |
| Produits des fournisseurs | `GET /produits?q=&visible=` | `PATCH /produits/{id}/visibilite` `{ "visible", "motif" }` |
| Appels d'offres | `GET /appels-offres` | `POST /appels-offres/{id}/cloturer` `{motif}` |
| Conversations | depuis la fiche d'un utilisateur | `GET /conversations/{id}/messages?motif=…` — chaque lecture est inscrite au journal. |

## Écrans suggérés (menu latéral de l'admin)

Tableau de bord · Utilisateurs · Projets · Devis et propositions · Chantiers · Réclamations ·
Vérifications (KYC) · Avis · Matériaux · Appels d'offres · Argent (transactions, retraits) · Équipe · Journal.
