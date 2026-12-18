# Suivi des tâches P1 de la version 0.9 — état au 10/12/2026

Légende : **Fait** = codé et vérifié par les scripts ; **Partiel** = l'essentiel est fait, un point
reste (indiqué) ; **Équipe** = recette ou décision hors code.

| N° | Tâche | État | Où / remarque |
|---|---|---|---|
| AC-02 | Bouton « Se connecter » avec remplissage automatique | Fait | Lecture des champs à l'appui. À recetter sur Chrome Android. |
| AC-03 | Renvoi du code et limitation | Fait | 60 s, 3/heure, 5 min, blocage 15 min après 3 erreurs. |
| AP-01 | Bienvenue et premiers pas | Fait | `GET /api/compte/accueil`, composant `gj-accueil`. |
| AP-02 | Jauge « Profil complet à X % » | Fait | Annexe C5 ; profil complet devant dans la recherche. |
| AP-03 | Tableau de bord par profil | Fait | Actions C6 + « À faire maintenant ». |
| AP-06 | Mots simples | Fait | Écrans utilisateurs ; l'espace administrateur garde ses termes. |
| AP-08 | Logo et charte | Fait | Nouveau logo validé (maison sur la pièce d'or), palette officielle. Le plan citait encore l'ancien logo. |
| PJ-01 | Photos et délai | Fait | Compression < 500 Ko, délai obligatoire. |
| PJ-02 | Jalons facultatifs | Fait | Plus aucun jalon à la publication ; étapes du devis (R-02). |
| PJ-03 | Modifier ou retirer un projet | Fait | Prestataires prévenus. |
| AN-01 | Annuaire du client | Fait | Plus « Demander un devis » depuis la fiche. |
| AN-04 | Corps de métier alphabétiques | Fait | `GET /api/public/listes` ; libellés haoussa à relire. |
| DV-01 à DV-03 | Recettes du devis, de l'acceptation, de la confirmation | Équipe | Rejoués par `parcours_p1.py` et `parcours_plan09.py` ; recette à l'écran à faire. |
| DV-04 | Avance dans le devis | Fait | Plafond 20/25/30 %, remboursement R-10. La suite (PA-03) est en alpha. |
| DV-05 | Proposition d'études acceptable | Fait | Délai, durées, double envoi bloqué. |
| DC-01 | Contrat généré | Fait | CT-01 / CT-02, accepté par les deux parties, dépôt fermé avant. |
| DC-03 | Avenant | Fait | Ajout d'étape, modification d'étape non financée, délai. |
| DC-04 | Procès-verbaux | Fait | Constat d'étape automatique, réception avec réserves. |
| DC-07 | Conditions générales en versions | Fait | Texte 1.0 = projet à faire valider par un juriste (FD-02). |
| CH-01 | Recette preuve / validation / correction | Équipe | Rejoué par les scripts. |
| CH-02 | Étapes lisibles sur téléphone | Fait | Cartes, % réalisé, vignettes des photos. |
| PA-01 | Mode démonstration explicite | Fait | Bandeau, aucun numéro prérempli, « Paiement bientôt disponible ». |
| PA-02 | Libellé de la garde des fonds | Fait | Sous les montants du chantier ; plus de « solde » chez le client. |
| PA-15 | Étape fermée tant qu'elle n'est pas financée | Fait | Vérifié (409). |
| RM-01 | Réclamation retirable et expliquée | Fait | Déjà en place ; notifications C7 reformulées. |
| MA-01 | Catalogue consultable | Fait | Déjà en place (onglet Matériaux). |
| MA-02 | Recette du catalogue | Équipe | |
| MS-01 | Conversation rattachée au projet | Fait | Messagerie réécrite. |
| VC-02 | Supprimer ou remplacer un document | Fait | Fichier effacé du stockage. |
| LG-01 | Haoussa complet | Partiel | Toutes les chaînes traduites en brouillon ; **relecture par des locuteurs du métier** à faire (CSV fourni). |
| SE-01 | Test de cloisonnement | Fait | 88 vérifications. Point ouvert : fichiers publics par lien (voir API_PLAN_09). |
| SE-02, SE-04, EX-03 | Purge, HAPDP, démonstration séparée | Équipe | Hébergement et juridique. |
| FD-01, FD-02 | Société, propriété du code, avis juridique | Fondateur | |
| MO-01… | Application mobile Flutter | — | Hors de ce lot (code mobile non transmis). Le mobile peut suivre `docs/API_PLAN_09.md`. |

## Décisions à prendre (réglages prêts dans `application.yml`)

1. Délai de démarrage après l'avance : 7 jours par défaut (`GJ_AVANCE_DELAI_DEMARRAGE_J`).
2. « Professionnel confirmé » (plafond 30 %) : 2 chantiers terminés et note ≥ 4 par défaut.
3. Validation automatique à 48 h : active et écrite dans le contrat ; à confirmer par l'avis juridique.
4. Avance minimale : le code accepte un devis sans avance ; le plan parle de « 20 à 30 % ».

## Scripts de vérification (base PostgreSQL vide, backend en simulation)

`parcours_p1.py` (215) puis `parcours_admin.py` (105) ; base vide → `parcours_plan09.py` (148) puis
`parcours_cloisonnement.py` (88) ; base vide → `parcours_accueil.py` (42). Tests unitaires : 31.
