"""
SE-01 : test de cloisonnement. Un compte ne peut lire ni modifier aucun projet, devis, chantier,
contrat, proces-verbal, message, document de verification ou paiement d'un autre compte, ni par
l'interface ni par l'API. A lancer juste APRES parcours_plan09.py, sur la meme base.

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


def login(phone):
    r = call("POST", "/api/auth/login", body={"phone": phone, "password": "MotDePasse1"})
    return r["accessToken"], r["userId"]


client, client_id = login("+22791000011")      # client du chantier
art, art_id = login("+22792000011")             # artisan du chantier
intrus, intrus_id = login("+22791000012")       # autre client, sans lien
btp, btp_id = login("+22793000011")             # entreprise qui a perdu le devis

ch = call("GET", "/api/chantiers", client)[0]
C, P, K = ch["id"], ch["projetId"], ch["contratId"]
E = [e["id"] for e in ch["etapes"] if not e["avance"]]
docs = call("GET", f"/api/chantiers/{C}/documents", client)
PV = docs["procesVerbaux"][0]["id"]
AV = docs["avenants"][0]["id"]
D = ch["devisId"]
conv = ch["conversationId"]
brouillon = call("POST", "/api/clients/projets", client, {"titre": "Secret", "typeProjet": "AUTRE", "ville": "Niamey",
                                                          "delaiSouhaite": "1 an"})
B = brouillon["id"]
k = call("POST", "/api/kyc/soumissions", client, {"niveauVise": "NIVEAU_3_PIECE_IDENTITE", "typeDocument": "CNI",
                                                  "documentUrl": "/files/00000000-0000-0000-0000-000000000000.jpg"})

# ------------------------------------------------------------------ lectures interdites
for qui, jeton in (("intrus", intrus), ("entreprise", btp)):
    call("GET", f"/api/projets/{B}", jeton, expect=403)
    call("GET", f"/api/devis/projet/{P}", jeton, expect=403)
    call("GET", f"/api/devis/{D}", jeton, expect=403)
    call("GET", f"/api/chantiers/{C}", jeton, expect=403)
    call("GET", f"/api/chantiers/{C}/contacts", jeton, expect=403)
    call("GET", f"/api/chantiers/{C}/documents", jeton, expect=403)
    call("GET", f"/api/chantiers/{C}/reclamations", jeton, expect=403)
    call("GET", f"/api/contrats/{K}", jeton, expect=403)
    call("GET", f"/api/proces-verbaux/{PV}", jeton, expect=403)
    call("GET", f"/api/messagerie/conversations/{conv}", jeton, expect=403)
    call("GET", f"/api/messagerie/conversations/{conv}/messages", jeton, expect=403)
    check(call("GET", "/api/chantiers", jeton) == [], f"{qui} : Mes chantiers vide")
    check(all(c["id"] != conv for c in call("GET", "/api/messagerie/conversations", jeton)), f"{qui} : conversation invisible")
    check(all(s["id"] != k["id"] for s in call("GET", "/api/kyc/mes-soumissions", jeton)), f"{qui} : document de verification invisible")
    vue = call("GET", f"/api/projets/{P}", jeton, expect=[200, 403])
    if isinstance(vue, dict) and "projet" in vue:
        check(vue.get("escrow") is None, f"{qui} : montants du chantier caches sur la fiche du projet")

# ------------------------------------------------------------------ ecritures interdites
call("PUT", f"/api/clients/projets/{B}", intrus, {"titre": "Pirate"}, expect=403)
call("POST", f"/api/clients/projets/{B}/publier", intrus, {}, expect=403)
call("POST", f"/api/clients/projets/{B}/retirer", intrus, {}, expect=403)
call("POST", f"/api/devis/{D}/accepter", intrus, {}, expect=403)
call("POST", f"/api/devis/{D}/retirer", btp, {}, expect=403)
call("POST", f"/api/chantiers/{C}/simuler-depot", intrus, {}, expect=403)
call("POST", f"/api/chantiers/{C}/simuler-depot", art, {}, expect=403)
call("POST", f"/api/clients/jalons/{E[0]}/valider", intrus, {}, expect=403)
call("POST", f"/api/clients/jalons/{E[0]}/rejeter", art, {"motif": "x"}, expect=403)
call("POST", "/api/missions/jalons/preuve", btp, {"jalonId": E[0], "photoUrl": "/files/x.jpg"}, expect=403)
call("POST", f"/api/chantiers/{C}/reclamations", intrus, {"etapeId": E[0], "motif": "x"}, expect=403)
call("POST", f"/api/contrats/{K}/accepter", intrus, {}, expect=403)
call("POST", f"/api/contrats/{K}/avenants", intrus, {"type": "DELAI", "motif": "x", "nouveauDelai": "1 an"}, expect=403)
call("POST", f"/api/avenants/{AV}/accepter", intrus, {}, expect=403)
call("POST", f"/api/chantiers/{C}/reception", art, {}, expect=403)
call("POST", f"/api/proces-verbaux/{PV}/lever-reserves", intrus, {}, expect=403)
call("POST", f"/api/messagerie/conversations/{conv}/messages", intrus, {"contenu": "Bonjour"}, expect=403)
call("DELETE", f"/api/kyc/soumissions/{k['id']}", intrus, expect=403)
call("PUT", f"/api/kyc/soumissions/{k['id']}", intrus, {"documentUrl": "/files/y.jpg"}, expect=403)

# ------------------------------------------------------------------ roles
call("POST", "/api/devis", client, {"projetId": P, "etapes": [{"libelle": "x", "montantFcfa": 1}], "delai": "1 j"}, expect=403)
call("GET", "/api/admin/utilisateurs", intrus, expect=403)
call("GET", f"/api/admin/contrats/{K}", art, expect=403)
call("GET", "/api/chantiers", None, expect=401)
call("GET", f"/api/contrats/{K}", None, expect=401)

# ------------------------------------------------------------------ donnees personnelles
txt = json.dumps(call("GET", f"/api/prestataires/{art_id}", intrus), ensure_ascii=False)
check("+2279" not in txt and '"phone"' not in txt, "fiche publique : aucun numero de telephone (R-16)")
txt = json.dumps(call("GET", "/api/projets/ouverts", btp), ensure_ascii=False)
check("+2279" not in txt, "projets ouverts : aucun numero de telephone")

# ------------------------------------------------------------------ VC-02 : l'auteur supprime son document
call("DELETE", f"/api/kyc/soumissions/{k['id']}", client, expect=204)
check(all(s["id"] != k["id"] for s in call("GET", "/api/kyc/mes-soumissions", client)), "document supprime par son auteur (VC-02)")
k2 = call("POST", "/api/kyc/soumissions", client, {"niveauVise": "NIVEAU_3_PIECE_IDENTITE", "typeDocument": "Passeport",
                                                   "documentUrl": "/files/a.jpg"})
r = call("PUT", f"/api/kyc/soumissions/{k2['id']}", client, {"typeDocument": "CNI", "documentUrl": "/files/b.jpg"})
check(r["documentUrl"] == "/files/b.jpg" and r["typeDocument"] == "Carte d'identité", "document remplace tant qu'il est en attente (VC-02)")

# ------------------------------------------------------------------ AC-03 : code de connexion
tel = "+22796000099"
call("POST", "/api/auth/send-otp", body={"phone": tel, "email": "x99@test.ne"}, expect=[200, 202])
r = call("POST", "/api/auth/send-otp", body={"phone": tel, "email": "x99@test.ne"}, expect=409)
check("secondes" in r.get("message", ""), "renvoi du code refuse avant 60 secondes")
for i in range(2):
    call("POST", "/api/auth/verify-otp", body={"phone": tel, "code": "000000", "profileType": "ARTISAN"}, expect=[400, 401])
r = call("POST", "/api/auth/verify-otp", body={"phone": tel, "code": "000000", "profileType": "ARTISAN"}, expect=409)
check("bloqué pendant 15 minutes" in r.get("message", ""), "3 codes faux : numero bloque 15 minutes")
r = call("POST", "/api/auth/verify-otp", body={"phone": tel, "code": "123456", "profileType": "ARTISAN"}, expect=409)
check("bloqué" in r.get("message", ""), "meme un bon code est refuse pendant le blocage")
sql(f"update otp_verification set created_at = now() - interval '2 minutes' where phone = '{tel}'")
call("POST", "/api/auth/send-otp", body={"phone": tel, "email": "x99@test.ne"}, expect=409)

print()
print(f"{ok_count} verifications OK, {len(fails)} echec(s)")
for f in fails:
    print(" -", f)
raise SystemExit(1 if fails else 0)
