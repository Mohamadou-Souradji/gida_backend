"""
Plan de mise a niveau du 7 decembre 2026, version 0.9, lots A et B : rejoue le parcours central
(annexe C8) avec l'avance, le contrat, les avenants, les proces-verbaux et la reception.

Couvre : PJ-01 (delai obligatoire), AN-04 (listes alphabetiques), DV-04 (avance plafonnee R-07,
remboursee par etape R-10), DC-07 (conditions generales en versions), DC-01 (contrat genere,
accepte par les deux parties, depot ferme avant), DC-03 (avenants), DC-04 (proces-verbaux),
PA-15 (etape fermee tant qu'elle n'est pas financee), cloisonnement des documents.

Prerequis : base PostgreSQL VIDE, backend en mode simulation, GJ_ADMIN_PHONES=+22790000000.
    python scripts/parcours_plan09.py
"""
import json, os, re, subprocess, time, urllib.error, urllib.request, uuid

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


def inscrire(phone, profil, prenom, nom, cg=True):
    call("POST", "/api/auth/send-otp", body={"phone": phone, "email": phone[1:] + "@test.ne"}, expect=[200, 202])
    tmp = call("POST", "/api/auth/verify-otp", body={"phone": phone, "code": code_otp(phone), "profileType": profil})
    corps = {"temporaryToken": tmp["temporaryToken"], "profileType": profil, "nom": nom, "prenom": prenom,
             "adresse": "Niamey", "password": "MotDePasse1", "confirmPassword": "MotDePasse1"}
    if cg:
        corps["cgVersionAcceptee"] = "1.0"
    r = call("POST", "/api/auth/register", body=corps)
    return r["accessToken"], r["userId"]


def a_notif(token, morceau):
    return any(morceau in (n.get("contenu") or "") for n in call("GET", "/api/compte/notifications", token))


# ------------------------------------------------------------------ comptes
admin, _ = inscrire("+22790000000", "CLIENT_PARTICULIER", "Awa", "Admin")
client, client_id = inscrire("+22791000011", "CLIENT_PARTICULIER", "Moussa", "Issoufou", cg=False)
art, art_id = inscrire("+22792000011", "ARTISAN", "Aicha", "Maman")
btp, btp_id = inscrire("+22793000011", "ENTREPRISE_BTP", "Ali", "Kane")
autre, autre_id = inscrire("+22791000012", "CLIENT_PARTICULIER", "Hadiza", "Garba")
sql("update users set kyc_level='NIVEAU_2_IDENTITE_DECLAREE'")
sql(f"update entreprise_btp set nom_commercial='Kane BTP' where id='{btp_id}'")

# ------------------------------------------------------------------ AN-04, PJ-04 : listes
l = call("GET", "/api/public/listes")
metiers = [x["fr"] for x in l["corpsDeMetier"]]
check(len(metiers) == 19 and metiers[-1].startswith("Autre") and metiers[0] == "Carrelage"
      and metiers.index("Électricité du bâtiment") < metiers.index("Énergie solaire") < metiers.index("Étanchéité")
      and metiers.index("Maçonnerie") < metiers.index("Main-d'œuvre (manœuvre)"), "18 metiers + Autre, ordre alphabetique (R-17)")
check([x["code"] for x in l["typesProjet"]][-1] == "AUTRE" and len(l["typesProjet"]) == 7, "types de projet etendus au BTP")
check([x["fr"] for x in l["operateurs"]] == ["Airtel Money", "AMANA", "NITA"], "operateurs NITA, AMANA, Airtel Money")

# ------------------------------------------------------------------ DC-07 : conditions generales
cg = call("GET", "/api/public/conditions-generales")
check(cg["version"] == "1.0" and "Commission" in cg["contenu"] and cg["resume"], "conditions generales 1.0 servies")
moi = call("GET", "/api/compte/moi", client)
check(moi["cgAAccepter"] is True and moi["cgVersionCourante"] == "1.0", "client inscrit sans cocher : acceptation demandee")
check(call("GET", "/api/compte/moi", art)["cgAAccepter"] is False, "case cochee a l'inscription : version gardee")

# ------------------------------------------------------------------ PJ-01 : projet
base_projet = {"titre": "Maison F3 a Gamkalle", "typeProjet": "CONSTRUCTION", "description": "3 pieces",
               "ville": "Niamey", "quartier": "Gamkalle", "budgetEstimeFcfa": 10000000, "photos": ["/files/a.jpg"]}
call("POST", "/api/clients/projets", client, base_projet, expect=400)
p = call("POST", "/api/clients/projets", client, {**base_projet, "delaiSouhaite": "4 mois"})
P = p["id"]
call("POST", f"/api/clients/projets/{P}/publier", client)

# ------------------------------------------------------------------ DV-04 : avance plafonnee (R-07)
etapes = [{"libelle": "Fondations", "montantFcfa": 2500000, "dureeJours": 20},
          {"libelle": "Elevation des murs", "montantFcfa": 3000000, "dureeJours": 30},
          {"libelle": "Dalle et toiture", "montantFcfa": 2500000, "dureeJours": 25},
          {"libelle": "Finitions", "montantFcfa": 2000000, "dureeJours": 20}]
pl = call("GET", "/api/devis/mon-plafond-avance", art)
check(pl["plafondPct"] == 0 and "pièce d'identité" in pl["explication"], "sans identite verifiee : pas d'avance")
r = call("POST", "/api/devis", art, {"projetId": P, "etapes": etapes, "delai": "4 mois",
                                     "avanceMateriauxFcfa": 1000000}, expect=400)
check("pièce d'identité" in r.get("message", ""), "avance refusee sans identite verifiee")
sql(f"update users set kyc_level='NIVEAU_3_PIECE_IDENTITE' where id in ('{art_id}','{btp_id}')")
check(call("GET", "/api/devis/mon-plafond-avance", art)["plafondPct"] == 20, "identite verifiee : 20 %")
r = call("POST", "/api/devis", art, {"projetId": P, "etapes": etapes, "delai": "4 mois",
                                     "avanceMateriauxFcfa": 1500000, "avanceMainOeuvreFcfa": 1000000}, expect=400)
check("20 %" in r.get("message", "") and "2 000 000" in r.get("message", ""), "avance de 25 % bloquee au-dela du plafond")
call("POST", "/api/devis", art, {"projetId": P, "etapes": etapes, "delai": "4 mois", "avanceMateriauxFcfa": -1}, expect=400)
sql(f"update users set kyc_level='NIVEAU_5_DOCUMENTS_PROFESSIONNELS' where id='{btp_id}'")
check(call("GET", "/api/devis/mon-plafond-avance", btp)["plafondPct"] == 25, "documents professionnels : 25 %")
db = call("POST", "/api/devis", btp, {"projetId": P, "etapes": etapes[:2], "delai": "2 mois",
                                      "avanceMainOeuvreFcfa": 1375000})
check(db["plafondAvancePct"] == 25 and db["avanceFcfa"] == 1375000, "entreprise : avance de 25 % acceptee")

d = call("POST", "/api/devis", art, {"projetId": P, "etapes": etapes, "delai": "4 mois", "cleEnvoi": str(uuid.uuid4()),
                                     "avanceMateriauxFcfa": 1500000, "avanceMainOeuvreFcfa": 500000})
check(d["avanceFcfa"] == 2000000 and d["plafondAvancePct"] == 20, "avance de 20 % : 1 500 000 materiaux + 500 000 main-d'oeuvre")
v = call("GET", f"/api/devis/{d['id']}", client)
a = v["avance"]
check([e["avanceRembourseeFcfa"] for e in a["etapes"]] == [500000, 600000, 500000, 400000]
      and [e["aDeposerFcfa"] for e in a["etapes"]] == [2000000, 2400000, 2000000, 1600000]
      and [e["avanceRestanteFcfa"] for e in a["etapes"]] == [1500000, 900000, 400000, 0]
      and a["pourcentage"] == 20.0, "remboursement par etape, avance restante nulle a la fin (R-10, exemple du plan)")

# ------------------------------------------------------------------ acceptation, confirmation, contrat (DC-01)
call("POST", f"/api/devis/{d['id']}/accepter", client)
check(a_notif(art, "Moussa I. a accepté votre devis pour Maison F3 a Gamkalle."), "C7 devis accepte : confirmez")
r = call("POST", f"/api/devis/{d['id']}/confirmer", art)
C = r["escrowTransactionId"]
ch = call("GET", f"/api/chantiers/{C}", client)
e0 = [e for e in ch["etapes"] if e["avance"]]
check(len(e0) == 1 and e0[0]["numero"] == 0 and e0[0]["montantFcfa"] == 2000000 and ch["avanceFcfa"] == 2000000,
      "chantier : etape 0 avance de demarrage")
check([e["aDeposerFcfa"] for e in ch["etapes"] if not e["avance"]] == [2000000, 2400000, 2000000, 1600000]
      and ch["montantTotalFcfa"] == 10000000 and ch["montantADeposerFcfa"] == 10000000,
      "le client depose en tout le prix du contrat, jamais deux fois (R-10)")
check(ch["contratStatut"] == "A_SIGNER" and ch["simulationPossible"] is False and ch["gardeDesFonds"].startswith("Fonds gardés"),
      "contrat a signer, depot ferme, libelle de garde (PA-02)")
check(a_notif(client, "Le contrat de Maison F3 a Gamkalle est prêt.") and a_notif(art, "Le contrat de Maison F3 a Gamkalle est prêt."),
      "C7 contrat a signer pour les deux parties")
K = ch["contratId"]
k = call("GET", f"/api/contrats/{K}", art)
c = k["contenu"]
check(c["type"] == "CT-02" and c["titre"] == "Contrat de travaux simplifié" and c["cgVersion"] == "1.0"
      and len(c["etapes"]) == 4 and c["prixTotalFcfa"] == 10000000 and c["avance"]["montantFcfa"] == 2000000
      and c["prestataire"]["telephone"] == "+22792000011" and c["prestataire"]["verification"] == "Pièce d'identité vérifiée"
      and len(k["empreinte"]) == 64 and c.get("demonstration"), "contrat CT-02 genere depuis le devis (etapes, avance, parties, CG)")
check(any(x["titre"] == "Modification" for x in c["clauses"]), "clause : modification par avenant seulement")
call("GET", f"/api/contrats/{K}", autre, expect=403)
call("GET", f"/api/chantiers/{C}/documents", autre, expect=403)
call("POST", f"/api/chantiers/{C}/simuler-depot", client, {}, expect=409)
r = call("POST", f"/api/contrats/{K}/accepter", client, expect=409)
check("conditions générales" in r.get("message", ""), "contrat refuse tant que les CG ne sont pas acceptees (R-20)")
call("POST", "/api/compte/conditions-generales/accepter", client, {"version": "0.9"}, expect=409)
call("POST", "/api/compte/conditions-generales/accepter", client, {"version": "1.0"})
check(call("GET", "/api/compte/moi", client)["cgAAccepter"] is False, "CG acceptees")
call("POST", f"/api/contrats/{K}/avenants", client, {"type": "DELAI", "motif": "Pluies", "nouveauDelai": "5 mois"}, expect=409)
k = call("POST", f"/api/contrats/{K}/accepter", client)
check(k["contrat"]["statut"] == "A_SIGNER" and k["contrat"]["jAiAccepte"] and a_notif(art, "Moussa Issoufou a accepté le contrat"),
      "une partie a accepte, l'autre est prevenue")
k = call("POST", f"/api/contrats/{K}/accepter", art)
check(k["contrat"]["statut"] == "SIGNE" and k["contrat"]["signeLe"], "contrat signe par les deux parties")
call("POST", f"/api/contrats/{K}/accepter", art, expect=409)
check(a_notif(client, "Vous pouvez déposer l'avance et l'argent de l'étape 1."), "client invite a deposer")

# ------------------------------------------------------------------ depot : avance + etape 1, avance versee
E = {e["numero"]: e["id"] for e in ch["etapes"]}
call("POST", "/api/missions/jalons/preuve", art, {"jalonId": E[1], "photoUrl": "/files/p.jpg"}, expect=409)
ch = call("POST", f"/api/chantiers/{C}/simuler-depot", client, {})
st = {e["numero"]: e["statut"] for e in ch["etapes"]}
check(st[0] == "VERSEE" and st[1] == "ARGENT_SECURISE" and st[2] == "A_VENIR" and ch["montantDeposeFcfa"] == 4000000
      and ch["montantVerseFcfa"] == 2000000, "depot de l'avance et de l'etape 1, avance versee aussitot")
check(a_notif(art, "4 000 000 FCFA déposés pour Maison F3 a Gamkalle. Vous pouvez commencer.")
      and a_notif(art, "versés pour l'avance de démarrage"), "C7 argent depose et avance versee")
call("POST", "/api/missions/jalons/preuve", art, {"jalonId": E[0], "photoUrl": "/files/p.jpg"}, expect=409)
call("POST", "/api/missions/jalons/preuve", art, {"jalonId": E[2], "photoUrl": "/files/p.jpg"}, expect=409)

# ------------------------------------------------------------------ preuve, correction, validation : proces-verbaux (DC-04)
call("POST", "/api/missions/jalons/preuve", art, {"jalonId": E[1], "photoUrl": "/files/p1.jpg", "latitude": 13.5, "longitude": 2.1})
call("POST", f"/api/clients/jalons/{E[1]}/rejeter", client, {"motif": "Fouilles trop peu profondes"})
call("POST", "/api/missions/jalons/preuve", art, {"jalonId": E[1], "photoUrl": "/files/p2.jpg"})
call("POST", f"/api/clients/jalons/{E[1]}/valider", client)
docs = call("GET", f"/api/chantiers/{C}/documents", art)
pvs = docs["procesVerbaux"]
check(len(pvs) == 2 and pvs[0]["decision"] == "CORRECTION_DEMANDEE" and pvs[0]["motif"] == "Fouilles trop peu profondes"
      and pvs[1]["decision"] == "VALIDEE" and pvs[1]["etapeNumero"] == 1, "PV de correction puis PV de validation (CT-10)")
pv = call("GET", f"/api/proces-verbaux/{pvs[1]['id']}", client)
check(pv["contenu"]["etape"]["photos"] == ["/files/p2.jpg"] and pv["contenu"]["decidePar"] == "Moussa Issoufou"
      and pv["contenu"]["contrat"] == docs["contrat"]["numero"], "PV : photos, decideur, contrat")
call("GET", f"/api/proces-verbaux/{pvs[1]['id']}", autre, expect=403)
ch = call("GET", f"/api/chantiers/{C}", client)
check(ch["montantVerseFcfa"] == 4000000 and ch["avancementPct"] == 25, "etape 1 versee moins l'avance remboursee ; 25 % realise")

# ------------------------------------------------------------------ avenants (DC-03, R-12)
av = call("POST", f"/api/contrats/{K}/avenants", client, {"type": "AJOUT_ETAPE", "motif": "Ajouter une cloture",
                                                           "libelle": "Cloture", "montantFcfa": 800000, "dureeJours": 10})
check(av["statut"] == "PROPOSE" and av["jeLaiPropose"] and a_notif(art, "propose une modification de Maison F3"),
      "avenant propose, l'autre partie prevenue (C7)")
call("POST", f"/api/contrats/{K}/avenants", art, {"type": "DELAI", "motif": "x", "nouveauDelai": "5 mois"}, expect=409)
call("POST", f"/api/avenants/{av['id']}/accepter", client, expect=403)
av = call("POST", f"/api/avenants/{av['id']}/accepter", art)
ch = call("GET", f"/api/chantiers/{C}", client)
check(av["statut"] == "ACCEPTE" and ch["montantTotalFcfa"] == 10800000 and len(ch["etapes"]) == 6
      and [e for e in ch["etapes"] if e["numero"] == 5][0]["statut"] == "A_VENIR", "etape ajoutee, a financer avant execution")
call("POST", f"/api/contrats/{K}/avenants", art, {"type": "MODIF_ETAPE", "motif": "Toiture en tole", "etapeId": E[1],
                                                 "montantFcfa": 2600000}, expect=409)
av = call("POST", f"/api/contrats/{K}/avenants", art, {"type": "MODIF_ETAPE", "motif": "Toiture en tole", "etapeId": E[3],
                                                      "libelle": "Dalle et toiture en tole", "montantFcfa": 2200000})
av = call("POST", f"/api/avenants/{av['id']}/accepter", client)
ch = call("GET", f"/api/chantiers/{C}", client)
e3 = [e for e in ch["etapes"] if e["numero"] == 3][0]
check(av["montantAvantFcfa"] == 2500000 and e3["montantFcfa"] == 2200000 and e3["libelle"] == "Dalle et toiture en tole"
      and e3["aDeposerFcfa"] == 1700000 and ch["montantTotalFcfa"] == 10500000, "etape non financee modifiee")
av = call("POST", f"/api/contrats/{K}/avenants", art, {"type": "DELAI", "motif": "Saison des pluies", "nouveauDelai": "5 mois"})
r = call("POST", f"/api/avenants/{av['id']}/refuser", client, {"motif": "Non"})
check(r["statut"] == "REFUSE" and call("GET", f"/api/chantiers/{C}", client)["delai"] == "4 mois", "avenant refuse : contrat inchange")
av = call("POST", f"/api/contrats/{K}/avenants", art, {"type": "DELAI", "motif": "Saison des pluies", "nouveauDelai": "5 mois"})
call("POST", f"/api/avenants/{av['id']}/retirer", client, expect=403)
call("POST", f"/api/avenants/{av['id']}/retirer", art)
check(len(call("GET", f"/api/contrats/{K}", client)["avenants"]) == 4, "avenants gardes avec le contrat")

# ------------------------------------------------------------------ fin du chantier, reception (CT-11)
call("POST", f"/api/chantiers/{C}/reception", client, {}, expect=409)
call("POST", f"/api/chantiers/{C}/simuler-depot", client, {"toutesLesEtapes": True})
for n in (2, 3, 4, 5):
    call("POST", "/api/missions/jalons/preuve", art, {"jalonId": [e["id"] for e in ch["etapes"] if e["numero"] == n][0], "photoUrl": f"/files/e{n}.jpg"})
    call("POST", f"/api/clients/jalons/{[e['id'] for e in ch['etapes'] if e['numero'] == n][0]}/valider", client)
ch = call("GET", f"/api/chantiers/{C}", client)
check(ch["statut"] == "TERMINE" and ch["montantVerseFcfa"] == 10500000 and ch["avancementPct"] == 100,
      "tout le prix verse, avance comprise, sans double paiement")
docs = call("GET", f"/api/chantiers/{C}/documents", client)
check(docs["receptionPossible"] and not docs["avenantPossible"], "reception possible")
check(not call("GET", f"/api/chantiers/{C}/documents", art)["receptionPossible"], "seul le client receptionne")
call("POST", f"/api/chantiers/{C}/reception", client, {"reserves": ["Reprendre l'enduit"]}, expect=400)
pv = call("POST", f"/api/chantiers/{C}/reception", client, {"reserves": ["Reprendre l'enduit", "Changer une porte"],
                                                           "delaiLeveeJours": 15})
check(pv["type"] == "RECEPTION" and pv["decision"] == "AVEC_RESERVES" and len(pv["reserves"]) == 2
      and pv["jePeuxLeverReserves"], "PV de reception avec reserves et delai")
check(a_notif(art, "avec 2 réserve(s) à lever sous 15 jours"), "prestataire prevenu de la reception")
call("POST", f"/api/chantiers/{C}/reception", client, {}, expect=409)
call("POST", f"/api/proces-verbaux/{pv['id']}/lever-reserves", art, expect=403)
pv = call("POST", f"/api/proces-verbaux/{pv['id']}/lever-reserves", client)
check(pv["reservesLeveesLe"] and not pv["jePeuxLeverReserves"], "reserves levees")
check(len(call("GET", f"/api/chantiers/{C}/documents", client)["procesVerbaux"]) == 7, "7 proces-verbaux au dossier")

# ------------------------------------------------------------------ administration
call("GET", f"/api/admin/contrats/{K}", client, expect=403)
check(call("GET", f"/api/admin/contrats/{K}", admin)["contrat"]["numero"] == docs["contrat"]["numero"], "l'administration lit le contrat")

print()
print(f"{ok_count} verifications OK, {len(fails)} echec(s)")
for f in fails:
    print(" -", f)
raise SystemExit(1 if fails else 0)
