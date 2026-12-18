# Réponse au rapport de tests du 9 décembre 2026

Rapport : « Documentation des tests par profil — Gida Jari » (4 profils : fournisseur, client, entreprise BTP, ONG avec droits d'administration).

Les tests de l'équipe ont été faits sur la version déployée, **avant** le plan de mise à niveau 0.9 (lots A à D). Chaque anomalie a donc été rejouée sur la version actuelle. Le script `scripts/parcours_recette_9dec.py` reprend les mêmes comptes et les mêmes données que le rapport. Résultat : **113 vérifications, 0 échec**.

## Anomalies

| # | Anomalie | Statut | Correction |
|---|---|---|---|
| A1 | L'ONG-administrateur valide ses propres documents | **Corrigé** | Le serveur refuse avec un 403 qu'un membre de l'équipe approuve ou rejette ses propres documents, ou change son propre niveau. À l'écran, les boutons sont remplacés par « Ce sont vos propres documents : un autre membre de l'équipe doit décider. » |
| A2 | Même NIF accepté sur deux comptes | **Corrigé** | Le NIF et le RCCM doivent être uniques entre entreprises BTP, fournisseurs et ONG. La comparaison ignore les espaces, les tirets et la casse. En cas de doublon : 409 « Ce NIF est déjà utilisé par un autre compte ». |
| A3 | Une seule zone de livraison gardée | **Corrigé** | Le serveur garde toutes les zones, et elles sont maintenant normalisées (« Niamey, Dosso, Kollo, Makalondi »). La recherche par zone trouve le fournisseur. |
| A4 | Photos de la vitrine absentes de la fiche publique | **Corrigé (lot A/C)** | La fiche publique renvoie les photos ; c'est vérifié par le script. |
| A5 | Code du projet affiché au lieu du titre (« Mes devis ») | **Corrigé (lot A)** | Le titre du projet est affiché. |
| A6 | Messages illisibles (texte blanc sur fond clair) | **Corrigé** | Vos messages s'affichent en bleu avec du texte blanc, ceux du correspondant en blanc avec du texte foncé. |
| A7 | En-tête de conversation sans nom ni projet | **Corrigé** | L'en-tête montre l'avatar avec les initiales, le nom, le profil et le projet. |
| A8 | Double clic : message envoyé deux fois | **Corrigé** | Un même message envoyé par la même personne dans les 10 secondes n'est enregistré et notifié qu'une fois. Le bouton est aussi bloqué pendant l'envoi. |
| A9 | Texte « pièce d'identité validée » pour un justificatif de domicile | **Corrigé** | Le message est maintenant « Votre justificatif de domicile est validé. » |
| A10 | Historique de la fiche utilisateur vide après décisions | **Corrigé** | L'historique inclut les décisions prises sur les documents de l'utilisateur. |
| A11 | Le fichier reste sélectionné après ajout d'une réalisation | **Corrigé** | Le champ est vidé après l'ajout. |
| A12 | Type de document libre / incohérent avec le niveau | **Corrigé** | Une liste fermée de types est proposée selon le niveau demandé, et le serveur refuse tout autre type (400). L'ancien code « CNI » est accepté et devient « Carte d'identité ». |
| A13 | Nom du responsable perdu quand la raison sociale est saisie | **Corrigé** | La raison sociale est affichée comme nom du compte, et le responsable est gardé. Il apparaît sur « Mon compte » et sur la fiche publique. |
| A14 | Catégories en double (« fer », « FER », « Fer ») | **Corrigé** | La catégorie est ramenée à la liste de référence (« Fer »). L'écran catalogue propose la liste. |

## Point à confirmer : devis au-dessus du budget

Choix fait : **ne pas bloquer**. Le budget du client est indicatif, et un devis honnête peut le dépasser.

- **Client :** voit « Au-dessus de votre budget indicatif de X FCFA » sur le devis.
- **Prestataire :** est averti au moment de rédiger son devis.

**À confirmer par le fondateur :** faut-il bloquer au-delà d'un seuil, par exemple +30 % ?

## « Reste à tester » (partie 9 du rapport)

Tout est couvert par les scripts automatiques :

- **Acceptation d'un devis, contrat, dépôt, avance versée :** `parcours_recette_9dec.py` et `parcours_plan09.py`.
- **Preuve d'étape avec position GPS, puis validation et versement :** `parcours_recette_9dec.py`.
- **Refus d'un document avec motif :** l'utilisateur voit « Refusé » et le motif.
- **ONG :**
  - publication d'un appel d'offres ;
  - lecture des candidatures ;
  - candidature retenue, avec notification.
- **Demande de prix au fournisseur :** elle arrive dans sa messagerie.
- **Profil Ingénieur / Architecte :**
  - offre par phases ;
  - le client la voit, l'accepte, et l'ingénieur est prévenu.

## Recommandation

Le compte qui a des droits d'administration (+22790000000) est aussi un compte ONG. Il est conseillé de **séparer les comptes d'administration des comptes métier**. La règle A1 empêche désormais l'autovalidation, mais un compte dédié à l'équipe reste plus sûr et plus lisible dans les historiques.

## Non-régression

| Contrôle | Résultat |
|---|---|
| `parcours_p1.py` | 215 OK |
| `parcours_admin.py` | 105 OK |
| `parcours_plan09.py` | 148 OK |
| `parcours_cloisonnement.py` | 88 OK |
| `parcours_accueil.py` | 42 OK |
| `parcours_recette_9dec.py` | 113 OK |
| Tests unitaires | 31/31 |

## Déploiement

La migration `V12__recette_9_decembre.sql` ajoute `users.nom_responsable`, que Flyway applique au démarrage.

Avant le déploiement, vérifier qu'aucun NIF n'est déjà en double en production : les doublons existants restent en place, seule une nouvelle saisie est refusée.
