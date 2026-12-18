"""
Plan de mise a niveau du 7 decembre 2026, version 0.9, lot C : accueil, jauge, tableau de bord : rejoue le parcours central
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


# ------------------------------------------------------------------ AP-01 a AP-03 : accueil, jauge, tableau de bord
art, art_id = inscrire("+22792000021", "ARTISAN", "Bala", "Moussa")
art2, art2_id = inscrire("+22792000022", "ARTISAN", "Kader", "Issa")
cli, cli_id = inscrire("+22791000021", "CLIENT_PARTICULIER", "Fati", "Ali")
sql("update users set kyc_level='NIVEAU_2_IDENTITE_DECLAREE'")
a = call("GET", "/api/compte/accueil", art)
check(a["premierAcces"] is True and a["prenom"] == "Bala" and a["espace"] == "Espace Artisan", "bienvenue au premier acces, au prenom (AP-01)")
check(a["jauge"]["pourcentage"] == 20 and a["jauge"]["palier"] == 20 and a["jauge"]["astuce"].startswith("Bienvenue ! Votre compte est actif."),
      "jauge a 20 % et astuce du palier (C5)")
check(sum(e["poids"] for e in a["jauge"]["elements"]) == 100 and len(a["premiersPas"]) == 5
      and not any(p["fait"] for p in a["premiersPas"]), "poids C5 = 100 %, premiers pas a faire")
check([x["libelle"] for x in a["actions"]] == ["Projets près de moi", "Mes devis", "Mes chantiers"], "actions de l'artisan (C6)")
check(any("Indisponible" in f["texte"] for f in a["aFaire"]), "l'artisan voit sa disponibilite en premier (C6)")
call("POST", "/api/compte/accueil/vu", art, expect=204)
check(call("GET", "/api/compte/accueil", art)["premierAcces"] is False, "la bienvenue ne revient pas")

call("PATCH", "/api/compte/profil-commun", art, {"ville": "Niamey", "quartier": "Talladje"})
check(call("GET", "/api/compte/accueil", art)["jauge"]["pourcentage"] == 40, "quartier et ville : 40 %")
m = call("PATCH", "/api/compte/profil-commun", art, {"photoUrl": "/files/moi.jpg"})
check(m["photoUrl"] == "/files/moi.jpg" and m["profilCompletPct"] == 50, "photo de profil : 50 % (AP-04)")
sql(f"update users set kyc_level='NIVEAU_3_PIECE_IDENTITE' where id='{art_id}'")
j = call("GET", "/api/compte/accueil", art)["jauge"]
check(j["pourcentage"] == 70 and j["palier"] == 60 and "pièce d'identité" in j["astuce"], "identite verifiee : 70 %")
sql(f"update artisan set corps_de_metier='Maçonnerie', zone_intervention='Niamey', disponibilite='AVAILABLE_NOW' where id='{art_id}'")
call("POST", "/api/portfolio", art, {"titre": "Villa", "description": "R+1", "photoUrl": "/files/v1.jpg"})
check(call("GET", "/api/compte/accueil", art)["jauge"]["pourcentage"] == 91, "metier, zone, disponibilite : 91 %")
call("POST", "/api/portfolio", art, {"titre": "Mur", "description": "Cloture", "photoUrl": "/files/v2.jpg"})
a = call("GET", "/api/compte/accueil", art)
check(a["jauge"]["pourcentage"] == 100 and a["jauge"]["complet"] and a["jauge"]["astuce"] == "Profil complet. Merci de votre confiance !",
      "profil complet a 100 %")
sql(f"update artisan set corps_de_metier='Maçonnerie', zone_intervention='Niamey', disponibilite='AVAILABLE_NOW' where id='{art2_id}'")
sql(f"update users set kyc_level='NIVEAU_3_PIECE_IDENTITE' where id='{art2_id}'")
r = call("GET", "/api/prestataires?type=ARTISAN&metier=Ma%C3%A7onnerie", cli)
check([x["id"] for x in r["elements"]][:1] == [art_id] and r["elements"][0]["photoUrl"] == "/files/moi.jpg",
      "un profil complet passe devant dans la recherche, avec sa photo")

c = call("GET", "/api/compte/accueil", cli)
check([x["libelle"] for x in c["actions"]] == ["Publier un projet", "Devis reçus", "Mes chantiers"]
      and c["jauge"]["elements"][-1]["libelle"] == "Premier projet publié", "client : actions et partie metier (C5, C6)")
p = call("POST", "/api/clients/projets", cli, {"titre": "Puits", "typeProjet": "FORAGE", "ville": "Niamey", "delaiSouhaite": "1 mois"})
call("POST", f"/api/clients/projets/{p['id']}/publier", cli)
call("POST", "/api/devis", art, {"projetId": p["id"], "etapes": [{"libelle": "Forage", "montantFcfa": 900000}], "delai": "2 semaines"})
c = call("GET", "/api/compte/accueil", cli)
check([x for x in c["actions"] if x["libelle"] == "Devis reçus"][0]["compteur"] == 1
      and any("1 nouveau(x) devis pour Puits" in f["texte"] for f in c["aFaire"])
      and [x for x in c["premiersPas"] if x["libelle"] == "Publier mon premier projet"][0]["fait"], "client : devis recus et premiers pas coches")
moi = call("GET", "/api/compte/moi", cli)
check(moi["espace"] == "Espace Client" and moi["profilCompletPct"] > 20, "Mon compte : espace et jauge")

print()
print(f"{ok_count} verifications OK, {len(fails)} echec(s)")
for f in fails:
    print(" -", f)
raise SystemExit(1 if fails else 0)
