"""
Parcours de bout en bout des corrections P1 du test pilote (dossier de mise a jour du 11/11/2026).

Couvre : projet sans etape avec photos et delai (RG-11), modification (RG-12), devis en etapes
(RG-14 a RG-18), proposition d'etudes (RG-19, RG-20), conversation par projet (RG-31, AN-04),
telephones caches avant acceptation (RG-34), mode demonstration (RG-21 a RG-23), versement retenu
sans identite verifiee (RG-09), reclamation par etape (RG-28 a RG-30), materiaux (RG-36, RG-37),
trouver un prestataire (RG-44 a RG-46), "Mes chantiers" filtre (RG-40), message de connexion (RG-03).

Prerequis :
  - base PostgreSQL VIDE, backend demarre en mode simulation (email/SMS et Mobile Money) avec
    GJ_ADMIN_PHONES=+22790000000 et sa sortie console redirigee dans un fichier ;
  - psql accessible (les niveaux de verification de depart sont poses en SQL pour aller vite).

    python scripts/parcours_p1.py
Variables : GJ_API (http://localhost:8080), GJ_LOG (backend.log), GJ_PSQL (commande psql complete).
"""
import json, os, re, subprocess, sys, time, urllib.error, urllib.request, uuid

BASE = os.environ.get("GJ_API", "http://localhost:8080")
LOG = os.environ.get("GJ_LOG", "backend.log")
PSQL = os.environ.get("GJ_PSQL", "psql -h localhost -p 5432 -U gida_jari -d gida_jari")
ok_count, fails = 0, []


def call(method, path, token=None, body=None, expect=200):
    global ok_count
    h = {"Content-Type": "application/json"}
    if token:
        h["Authorization"] = "Bearer " + token
    data = json.dumps(body).encode() if body is not None else None
    req = urllib.request.Request(BASE + path, data=data, method=method, headers=h)
    try:
        with urllib.request.urlopen(req) as r:
            status, txt = r.status, r.read().decode()
    except urllib.error.HTTPError as e:
        status, txt = e.code, e.read().decode()
    res = json.loads(txt) if txt and txt.strip()[:1] in "[{" else txt
    exp = expect if isinstance(expect, (list, tuple)) else [expect]
    if status in exp:
        ok_count += 1
    else:
        fails.append(f"{method} {path} -> {status} (attendu {expect}) : {txt[:300]}")
        print("ECHEC", fails[-1])
    return res


def check(cond, label):
    global ok_count
    if cond:
        ok_count += 1
    else:
        fails.append(label)
        print("ECHEC", label)


def sql(q):
    out = subprocess.run(PSQL + " -tA -c \"" + q.replace('"', '\\"') + "\"", shell=True, capture_output=True, text=True)
    if out.returncode != 0:
        print("SQL", out.stderr)
    return out.stdout.strip()


def code_otp(phone):
    for _ in range(20):
        with open(LOG, encoding="utf-8", errors="ignore") as f:
            codes = re.findall(r">>> CODE OTP \(dev uniquement\) pour " + re.escape(phone) + r".*?: (\d{6})", f.read())
        if codes:
            return codes[-1]
        time.sleep(0.3)
    raise SystemExit("Code OTP introuvable pour " + phone)


def inscrire(phone, profil, prenom, nom):
    call("POST", "/api/auth/send-otp", body={"phone": phone, "email": phone[1:] + "@test.ne"}, expect=[200, 202])
    tmp = call("POST", "/api/auth/verify-otp", body={"phone": phone, "code": code_otp(phone), "profileType": profil})
    r = call("POST", "/api/auth/register", body={"temporaryToken": tmp["temporaryToken"], "profileType": profil,
                                                  "nom": nom, "prenom": prenom, "adresse": "Niamey",
                                                  "password": "MotDePasse1", "confirmPassword": "MotDePasse1",
                                                  "cgVersionAcceptee": "1.0"})
    return r["accessToken"], r["userId"]


def notifs(token):
    return call("GET", "/api/compte/notifications", token)


def a_notif(token, morceau):
    return any(morceau in (n.get("contenu") or "") for n in notifs(token))


def sans_telephone(obj, label):
    txt = json.dumps(obj, ensure_ascii=False)
    check('"phone"' not in txt and "+2279" not in txt, label + " : aucun numero de telephone")


# ------------------------------------------------------------------ comptes
ADMIN = "+22790000000"
admin, _ = inscrire(ADMIN, "CLIENT_PARTICULIER", "Awa", "Admin")
client, client_id = inscrire("+22791000001", "CLIENT_PARTICULIER", "Moussa", "Issoufou")
client2, client2_id = inscrire("+22791000002", "CLIENT_PARTICULIER", "Hadiza", "Garba")
art, art_id = inscrire("+22792000001", "ARTISAN", "Aicha", "Maman")
art2, art2_id = inscrire("+22792000002", "ARTISAN", "Ibrahim", "Sani")
btp, btp_id = inscrire("+22793000001", "ENTREPRISE_BTP", "Ali", "Kane")
ing, ing_id = inscrire("+22794000001", "INGENIEUR_ARCHITECTE", "Zara", "Abdou")
fou, fou_id = inscrire("+22795000001", "FOURNISSEUR_MATERIAUX", "Issa", "Boubacar")

# Niveaux de depart (le parcours de verification a ses propres tests) : identite declaree pour
# tous ; l'entreprise a deja le badge "Identite verifiee", l'artisane pas encore (RG-09).
sql("update users set kyc_level='NIVEAU_2_IDENTITE_DECLAREE'")
sql(f"update users set kyc_level='NIVEAU_3_PIECE_IDENTITE' where id='{btp_id}'")
sql(f"update artisan set corps_de_metier='Maconnerie', zone_intervention='Niamey' where id in ('{art_id}','{art2_id}')")
sql(f"update entreprise_btp set nom_commercial='Kane BTP', domaine_activite='Maconnerie' where id='{btp_id}'")
sql(f"update ingenieur_architecte set specialite='Architecte' where id='{ing_id}'")
sql(f"update fournisseur_materiaux set nom_boutique='Quincaillerie Issa', zones_livraison='Niamey, Dosso', frais_livraison_fcfa=5000 where id='{fou_id}'")

# RG-03
r = call("POST", "/api/auth/login", body={"phone": "+22791000001", "password": "mauvais"}, expect=401)
check(isinstance(r, dict) and r.get("message") == "Numéro ou mot de passe incorrect.", "RG-03 message de connexion")
call("POST", "/api/auth/login", body={"phone": "+22791000001", "password": "MotDePasse1"})

# Configuration publique (D-04)
conf = call("GET", "/api/public/configuration")
check(conf["modeDemonstration"] is True and "aucun argent" in conf["bandeau"] and conf["paiementActif"] is False,
      "configuration : mode demonstration et bandeau")

# Disponibilite (RG-46)
call("PATCH", "/api/artisans/disponibilite?statut=AVAILABLE_NOW", art)

# ------------------------------------------------------------------ projet (RG-11, RG-12)
projet_req = {"titre": "Maison F3 a Koira Kano", "typeProjet": "Construction", "description": "Maison de 3 pieces",
              "ville": "Niamey", "quartier": "Koira Kano", "delaiSouhaite": "4 mois", "budgetEstimeFcfa": 15000000,
              "photos": ["/api/files/a.jpg", "/api/files/b.jpg"]}
call("POST", "/api/clients/projets", client, {**projet_req, "photos": [f"/api/files/{i}.jpg" for i in range(7)]}, expect=400)
p = call("POST", "/api/clients/projets", client, projet_req)
P = p["id"]
check(p["statut"] == "BROUILLON" and p["photos"] == ["/api/files/a.jpg", "/api/files/b.jpg"]
      and p["localisation"] == "Niamey, Koira Kano" and p["delaiSouhaite"] == "4 mois", "projet cree sans etape")
p = call("POST", f"/api/clients/projets/{P}/publier", client)
check(p["statut"] == "PUBLIE" and p["publie"] is True, "projet publie")
ouverts = call("GET", "/api/projets/ouverts?zone=koira", art)
check(any(x["id"] == P for x in ouverts), "projets ouverts filtres par zone")
check(not any(x["id"] == P for x in call("GET", "/api/projets/ouverts?zone=Zinder", art)), "filtre zone exclut")
sans_telephone(ouverts, "carte de projet")
check(ouverts[0]["clientResume"] == "Moussa I.", "prenom et initiale du client (RG-13)")

# Second projet d'un autre client pour verifier la conversation (AN-04)
p2 = call("POST", "/api/clients/projets", client2, {**projet_req, "titre": "Cloture", "photos": []})
call("POST", f"/api/clients/projets/{p2['id']}/publier", client2)
call("POST", "/api/messagerie/messages", art, {"destinataireId": client2_id, "projetId": p2["id"], "contenu": "Bonjour Hadiza"})

# ------------------------------------------------------------------ proposition d'etudes (RG-19, RG-20)
cle = str(uuid.uuid4())
prop_req = {"projetId": P, "titre": "Plans et suivi", "delai": "6 semaines", "cleEnvoi": cle,
            "phases": [{"libelle": "Plans", "montantFcfa": 400000, "dureeJours": 20},
                       {"libelle": "Suivi de chantier", "montantFcfa": 600000, "dureeJours": 120}]}
pr = call("POST", "/api/experts/propositions", ing, prop_req)
pr2 = call("POST", "/api/experts/propositions", ing, prop_req)
check(pr["id"] == pr2["id"], "double envoi d'une proposition : une seule (RG-20)")
call("POST", f"/api/experts/propositions/{pr['id']}/envoyer", ing)
call("POST", f"/api/experts/propositions/{pr['id']}/envoyer", ing)
n = [x for x in notifs(client) if "vous propose une étude" in (x.get("contenu") or "")]
check(len(n) == 1 and "Zara Abdou, architecte, vous propose une étude pour Maison F3" in n[0]["contenu"],
      "une seule notification de proposition (C7)")
recues = call("GET", "/api/clients/propositions", client)
check(recues[0]["montantTotalFcfa"] == 1000000 and recues[0]["phases"][1]["montantFcfa"] == 600000, "montants visibles")
call("POST", f"/api/clients/propositions/{pr['id']}/accepter", client)
check(a_notif(ing, "votre proposition d'études pour Maison F3 a Koira Kano est acceptée"), "ingenieur prevenu (AN-14)")

# ------------------------------------------------------------------ devis (RG-14 a RG-18)
etapes = [{"libelle": "Fondations", "montantFcfa": 4000000, "dureeJours": 20},
          {"libelle": "Elevation des murs", "montantFcfa": 6000000, "dureeJours": 40},
          {"libelle": "Toiture et finitions", "montantFcfa": 4500000, "dureeJours": 30}]
cle = str(uuid.uuid4())
d1 = call("POST", "/api/devis", art, {"projetId": P, "etapes": etapes[:2], "delai": "3 mois", "compris": "Main d'oeuvre",
                                      "nonCompris": "Ciment", "cleEnvoi": cle})
d1b = call("POST", "/api/devis", art, {"projetId": P, "etapes": etapes[:2], "delai": "3 mois", "cleEnvoi": cle})
check(d1["id"] == d1b["id"] and d1["montantTotalFcfa"] == 10000000 and d1["statut"] == "ENVOYE", "devis : total calcule, double envoi")
check(a_notif(client, "Aicha Maman a répondu à Maison F3 a Koira Kano : 10 000 000 FCFA, 3 mois."), "notification nouveau devis (C7)")
d2 = call("POST", "/api/devis", art, {"projetId": P, "etapes": etapes, "delai": "3 mois et demi"})
check(d2["version"] == 2 and d2["montantTotalFcfa"] == 14500000, "nouvelle version du devis (RG-15)")
db = call("POST", "/api/devis", btp, {"projetId": P, "etapes": etapes[:1], "delai": "1 mois"})
da2 = call("POST", "/api/devis", art2, {"projetId": P, "etapes": etapes[:1], "delai": "1 mois"})
call("POST", "/api/devis", client, {"projetId": P, "etapes": etapes[:1], "delai": "1 mois"}, expect=403)

liste = call("GET", f"/api/devis/projet/{P}", client)
ids = [x["devis"]["id"] for x in liste]
check(d1["id"] not in ids and d2["id"] in ids and len(liste) == 3, "devis remplace masque, 3 devis cote a cote")
check(all(x["devis"]["statut"] == "VU" for x in liste), "devis ouverts -> Vu")
vue = [x for x in liste if x["devis"]["id"] == d2["id"]][0]
check(vue["commissionFcfa"] > 0 and vue["montantNetPrestataireFcfa"] == 14500000 - vue["commissionFcfa"]
      and vue["libelleNote"] == "Nouveau sur Gida Jari" and vue["devis"]["nombreEtapes"] == 3, "recapitulatif avec commission (RG-17)")
sans_telephone(liste, "devis recus")
check(a_notif(art, "Moussa I. a consulté votre devis pour Maison F3"), "notification devis consulte")

# Modifier le projet (RG-12) : les prestataires qui ont repondu sont prevenus
call("PUT", f"/api/clients/projets/{P}", client, {"delaiSouhaite": "5 mois", "photos": ["/api/files/c.jpg"]})
check(a_notif(btp, "Le client a modifié le projet Maison F3"), "prestataires prevenus de la modification")

# Accepter -> le prestataire refuse -> accepter un autre -> confirmation
call("POST", f"/api/devis/{db['id']}/accepter", client)
call("POST", f"/api/devis/{d2['id']}/accepter", client, expect=409)
check(a_notif(btp, "Moussa I. a accepté votre devis pour Maison F3 a Koira Kano."), "notification devis accepte (C7)")
call("POST", f"/api/devis/{db['id']}/refuser-acceptation", btp)
check(a_notif(client, "Kane BTP ne peut pas réaliser"), "client prevenu du refus du prestataire")
r = call("POST", f"/api/devis/{d2['id']}/accepter", client)
check(r["devis"]["statut"] == "ACCEPTE_EN_ATTENTE" and r["devis"]["echeanceConfirmation"], "accepte, 48 h pour confirmer")
call("PUT", f"/api/clients/projets/{P}", client, {"titre": "Autre"}, expect=409)
check(call("GET", "/api/chantiers", client) == [], "aucun chantier sans l'accord du prestataire (AN-03)")
call("POST", f"/api/devis/{d2['id']}/confirmer", art2, expect=403)
r = call("POST", f"/api/devis/{d2['id']}/confirmer", art)
check(r["statut"] == "CONFIRME" and r["escrowTransactionId"], "devis confirme")
C = r["escrowTransactionId"]
check(a_notif(art2, "Le client a choisi un autre devis pour Maison F3 a Koira Kano. Merci pour votre réponse."), "devis non retenu (C7)")
check(a_notif(client, "Le contrat de Maison F3 a Koira Kano est prêt."), "contrat a signer (C7)")
check(call("GET", f"/api/devis/{da2['id']}", art2)["devis"]["statut"] == "NON_RETENU", "autres devis non retenus")
call("POST", f"/api/clients/projets/{P}/engager", client, {"beneficiaireId": art_id}, expect=409)

# ------------------------------------------------------------------ chantier, conversation, contacts
ch = call("GET", f"/api/chantiers/{C}", client)
check(ch["statut"] == "EN_ATTENTE_DU_DEPOT" and [e["montantFcfa"] for e in ch["etapes"]] == [4000000, 6000000, 4500000]
      and ch["montantDeposeFcfa"] == 0 and ch["montantADeposerFcfa"] == 14500000, "etapes et montants du devis (AN-02)")
check(ch["conversationId"] is not None and ch["simulationPossible"] is False and ch["ingenieurSuivi"]["id"] == ing_id
      and ch["contratStatut"] == "A_SIGNER", "conversation du chantier ouverte, ingenieur rattache (D-07), depot ferme avant contrat")
call("POST", f"/api/chantiers/{C}/simuler-depot", client, {}, expect=409)
call("POST", f"/api/contrats/{ch['contratId']}/accepter", client)
call("POST", f"/api/contrats/{ch['contratId']}/accepter", art)
ch = call("GET", f"/api/chantiers/{C}", client)
check(ch["contratStatut"] == "SIGNE" and ch["simulationPossible"] is True, "contrat signe : depot ouvert (DC-01)")
check(call("GET", "/api/chantiers", btp) == [], "Mes chantiers filtre cote serveur (RG-40)")
call("GET", f"/api/chantiers/{C}", btp, expect=403)
check(len(call("GET", "/api/chantiers", ing)) == 1, "l'ingenieur rattache voit le chantier")
conv = call("POST", "/api/messagerie/conversations", art, {"destinataireId": client_id, "projetId": P})
check(conv["id"] == ch["conversationId"] and {x["id"] for x in conv["participants"]} == {art_id, client_id}
      and conv["projetTitre"] == "Maison F3 a Koira Kano", "Ecrire au client ouvre la bonne conversation (AN-04)")
sans_telephone(conv, "conversation")
contacts = call("GET", f"/api/chantiers/{C}/contacts", client)
check(contacts["telephonePrestataire"] == "+22792000001", "telephones visibles apres acceptation (RG-34)")
call("POST", "/api/messagerie/messages", client, {"destinataireId": art_id, "projetId": P, "contenu": "Bonjour Aicha, on commence quand ?"})
check(a_notif(art, "Moussa Issoufou : Bonjour Aicha"), "notification nouveau message (C7)")

# ------------------------------------------------------------------ depot simule, preuves, versement (RG-09, RG-21 a RG-27)
E = [e["id"] for e in ch["etapes"]]
call("POST", "/api/missions/jalons/preuve", art, {"jalonId": E[0], "photoUrl": "/api/files/p.jpg"}, expect=409)
ch = call("POST", f"/api/chantiers/{C}/simuler-depot", client, {})
check(ch["etapes"][0]["statut"] == "ARGENT_SECURISE" and ch["etapes"][1]["statut"] == "A_VENIR"
      and ch["montantDeposeFcfa"] == 4000000 and ch["statut"] == "EN_COURS", "depot de l'etape 1 seulement")
check(a_notif(art, "4 000 000 FCFA déposés pour Maison F3 a Koira Kano. Vous pouvez commencer."), "notification argent depose (C7)")
j = call("POST", "/api/missions/jalons/preuve", art, {"jalonId": E[0], "photoUrl": "/api/files/p.jpg"})
check(j["positionFournie"] is False, "preuve sans position acceptee (RG-25)")
check(a_notif(client, "Aicha Maman a envoyé la preuve de l'étape 1 (Fondations).")
      and a_notif(ing, "a envoyé la preuve de l'étape 1"), "client et ingenieur prevenus de la preuve (C7)")
call("POST", f"/api/clients/jalons/{E[0]}/rejeter", client, {"motif": "Fondation pas assez profonde"})
check(a_notif(art, "Le client demande une correction pour l'étape 1 : Fondation pas assez profonde."), "correction demandee")
call("POST", "/api/missions/jalons/preuve", art, {"jalonId": E[0], "photoUrl": "/api/files/p2.jpg", "latitude": 13.5, "longitude": 2.1})
call("POST", f"/api/clients/jalons/{E[0]}/valider", client)
ch = call("GET", f"/api/chantiers/{C}", art)
check(ch["etapes"][0]["statut"] == "VALIDEE" and ch["etapes"][0]["versementEnAttente"] is True and ch["montantVerseFcfa"] == 0,
      "versement retenu sans identite verifiee (RG-09)")
k = call("POST", "/api/kyc/soumissions", art, {"niveauVise": "NIVEAU_3_PIECE_IDENTITE", "typeDocument": "CNI", "documentUrl": "/api/files/cni.jpg"})
call("PATCH", f"/api/admin/kyc/{k['id']}/approuver", admin, {})
check(a_notif(art, "Votre pièce d'identité est validée. Vous avez le badge « Identité vérifiée »."), "texte de validation (AN-14)")
ch = call("GET", f"/api/chantiers/{C}", art)
check(ch["etapes"][0]["statut"] == "VERSEE" and ch["montantVerseFcfa"] == 4000000, "versement parti apres validation")
check(a_notif(art, "FCFA versés pour l'étape 1 (Fondations)"), "notification etape payee (C7)")

ch = call("POST", f"/api/chantiers/{C}/simuler-depot", client, {"toutesLesEtapes": True})
check(ch["montantDeposeFcfa"] == 14500000 and ch["montantADeposerFcfa"] == 0, "depot de tout le chantier")
call("POST", f"/api/chantiers/{C}/simuler-depot", art, {}, expect=403)

# ------------------------------------------------------------------ reclamation (RG-28 a RG-30)
call("POST", "/api/missions/jalons/preuve", art, {"jalonId": E[1], "photoUrl": "/api/files/m.jpg"})
rec = call("POST", f"/api/chantiers/{C}/reclamations", client, {"etapeId": E[1], "motif": "Murs fissures"})
R = rec["reclamation"]["id"]
check(rec["peutRetirer"] is True and "suspendu" in rec["encadre"]["ceQuiSePasse"] and "72 heures" in rec["encadre"]["delai"],
      "encadre de la reclamation (RG-29)")
check(a_notif(art, "Une réclamation est ouverte sur l'étape 2 (Elevation des murs). Répondez sous 48 h"), "autre partie prevenue (C7)")
ch = call("GET", f"/api/chantiers/{C}", client)
check(ch["statut"] == "EN_RECLAMATION" and ch["etapes"][1]["statut"] == "EN_RECLAMATION", "etape en reclamation")
call("POST", f"/api/clients/jalons/{E[1]}/valider", client, expect=409)
call("POST", f"/api/chantiers/{C}/reclamations", art, {"etapeId": E[1], "motif": "Doublon"}, expect=409)
# Les autres etapes continuent (D-06)
call("POST", "/api/missions/jalons/preuve", art, {"jalonId": E[2], "photoUrl": "/api/files/t.jpg"})
call("POST", f"/api/clients/jalons/{E[2]}/valider", client)
call("POST", f"/api/reclamations/{R}/retirer", art, expect=403)
r = call("POST", f"/api/reclamations/{R}/retirer", client)
check(r["reclamation"]["statut"] == "RETIREE", "reclamation retiree par son auteur")
check(call("GET", f"/api/chantiers/{C}", client)["etapes"][1]["statut"] == "PREUVE_ENVOYEE", "l'etape reprend son cours")
rec = call("POST", f"/api/chantiers/{C}/reclamations", client, {"etapeId": E[1], "motif": "Murs toujours fissures"})
R = rec["reclamation"]["id"]
check(any(x["reclamation"]["id"] == R for x in call("GET", "/api/admin/reclamations", admin)), "reclamation visible de l'equipe")
call("POST", f"/api/admin/reclamations/{R}/prendre-en-charge", admin)
call("POST", f"/api/admin/reclamations/{R}/decider", admin, {"decision": "PARTAGER", "texte": "Moitie versee, moitie remboursee",
                                                              "montantPrestataireFcfa": 7000000}, expect=400)
r = call("POST", f"/api/admin/reclamations/{R}/decider", admin, {"decision": "PARTAGER", "texte": "Moitie versee, moitie remboursee",
                                                                  "montantPrestataireFcfa": 3000000})
check(r["reclamation"]["statut"] == "RESOLUE", "decision ecrite")
check(a_notif(client, "est terminée. Consultez la décision : Moitie versee, moitie remboursee")
      and a_notif(art, "La médiation sur l'étape 2"), "les deux parties prevenues (C7 decision rendue)")
ch = call("GET", f"/api/chantiers/{C}", client)
check(ch["statut"] == "TERMINE" and ch["montantVerseFcfa"] == 4000000 + 3000000 + 4500000 and ch["montantRembourseFcfa"] == 3000000,
      "chantier termine, partage applique")
check(call("GET", f"/api/projets/{P}", client)["projet"]["statut"] == "TERMINE", "projet termine")
check(a_notif(client, "Votre chantier Maison F3 a Koira Kano est terminé. Donnez votre avis"), "notification chantier termine")

# ------------------------------------------------------------------ trouver un prestataire (RG-44 a RG-46)
res = call("GET", "/api/prestataires?type=ARTISAN", client)
noms = {c["id"]: c for c in res["elements"]}
check(art_id in noms and art2_id in noms and res["total"] == 2, "onglet Artisans")
check(noms[art2_id]["peutRecevoirDemande"] is False and noms[art2_id]["raisonIndisponible"], "indisponible grise (RG-46)")
check(call("GET", "/api/prestataires?type=ARTISAN&disponible=true", client)["total"] == 1, "filtre disponibilite")
check([c["id"] for c in call("GET", "/api/prestataires?type=INGENIEUR_ARCHITECTE", client)["elements"]] == [ing_id], "onglet Ingenieurs")
check(call("GET", "/api/prestataires?verifie=true", client)["total"] == 2, "filtre verification")
fiche = call("GET", f"/api/prestataires/{art_id}", client)
check(fiche["carte"]["libelleNote"] == "Nouveau sur Gida Jari" and "IDENTITE_VERIFIEE" in fiche["carte"]["badges"], "fiche publique (RG-45, RG-48)")
sans_telephone(fiche, "fiche publique")
p3 = call("POST", "/api/clients/projets", client, {**projet_req, "titre": "Puits", "photos": []})
call("POST", f"/api/clients/projets/{p3['id']}/publier", client)
call("POST", f"/api/clients/projets/{p3['id']}/demander-devis", client, {"prestataireId": art2_id}, expect=409)
conv = call("POST", f"/api/clients/projets/{p3['id']}/demander-devis", client, {"prestataireId": art_id})
check(conv["projetTitre"] == "Puits" and a_notif(art, "Moussa I. vous demande un devis pour Puits."), "demander un devis")
r = call("POST", f"/api/clients/projets/{p3['id']}/retirer", client)
check(r["statut"] == "RETIRE", "projet retire")

# ------------------------------------------------------------------ materiaux (RG-36, RG-37)
prod = call("POST", "/api/fournisseurs/catalogue", fou, {"nom": "Ciment CPA 45", "categorie": "Ciment", "unite": "sac",
                                                         "prixUnitaireFcfa": 6500, "stockDisponible": 200, "actif": True})
call("POST", "/api/fournisseurs/catalogue", fou, {"nom": "Fer de 10", "categorie": "Fer", "unite": "barre",
                                                  "prixUnitaireFcfa": 3500, "stockDisponible": 0, "actif": True})
m = call("GET", "/api/materiaux?q=ciment&zone=dosso", art)
check(m["total"] == 1 and m["elements"][0]["fournisseurNom"] == "Quincaillerie Issa" and m["elements"][0]["disponible"], "recherche materiaux")
check(call("GET", "/api/materiaux?categorie=fer", btp)["elements"][0]["disponible"] is False, "produit en rupture")
check(call("GET", "/api/materiaux?zone=zinder", client)["total"] == 0, "filtre zone de livraison")
call("GET", "/api/materiaux", fou, expect=403)
f = call("GET", f"/api/materiaux/fournisseurs/{fou_id}", client)
check(len(f["produits"]) == 2, "fiche fournisseur")
conv = call("POST", f"/api/materiaux/produits/{prod['id']}/demande-prix", client,
            {"quantite": 50, "lieu": "Koira Kano, Niamey", "dateSouhaitee": "2026-12-01"})
check(a_notif(fou, "Moussa Issoufou vous demande un prix pour 50 sac Ciment CPA 45."), "demande de prix (C7)")
msgs = call("GET", f"/api/messagerie/conversations/{conv['id']}/messages", fou)
check("Demande de prix : 50 sac de Ciment CPA 45, livraison à Koira Kano, Niamey, pour le 01/12/2026." in msgs[0]["contenu"],
      "demande de prix dans la messagerie")

print(f"\n{ok_count} verifications OK, {len(fails)} echec(s)")
for x in fails:
    print(" -", x)
sys.exit(1 if fails else 0)
