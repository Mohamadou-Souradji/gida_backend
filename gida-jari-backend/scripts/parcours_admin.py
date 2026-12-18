"""
Back-office "la main sur tout" : a lancer juste APRES parcours_p1.py, sur la meme base (il
reutilise ses comptes). Verifie : liste et fiche des utilisateurs, suspension (jeton refuse
immediatement), correction de profil, verification, mot de passe temporaire, message de l'equipe,
moderation des projets, devis, avis, produits, annulation d'un chantier, lecture journalisee
d'une conversation, droits par role.

    python scripts/parcours_p1.py && python scripts/parcours_admin.py
"""
import json, os, sys, urllib.error, urllib.request

BASE = os.environ.get("GJ_API", "http://localhost:8080")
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


def login(phone, mdp="MotDePasse1", expect=200):
    r = call("POST", "/api/auth/login", body={"phone": phone, "password": mdp}, expect=expect)
    return r.get("accessToken") if isinstance(r, dict) else None


admin = login("+22790000000")
client = login("+22791000001")
art = login("+22792000001")
fou = login("+22795000001")

# ------------------------------------------------------------------ qui sont les utilisateurs
moi = call("GET", "/api/admin/moi", admin)
check({"COMPTES_GERER", "CONTENU_MODERER", "CONVERSATIONS_LIRE"} <= set(moi["permissions"]), "permissions du super-admin")
tous = call("GET", "/api/admin/utilisateurs?taille=100", admin)
check(tous["total"] == 8, "8 utilisateurs listes")
clients = call("GET", "/api/admin/utilisateurs?profil=CLIENT_PARTICULIER", admin)
check(clients["total"] == 3 and all(u["phone"] and u["email"] for u in clients["elements"]),
      "clients : nom, telephone et email visibles par l'admin")
moussa = [u for u in clients["elements"] if u["phone"] == "+22791000001"][0]
check(moussa["nom"] == "Moussa Issoufou" and moussa["projets"] == 2 and moussa["chantiers"] == 1, "activite du client")
check(call("GET", "/api/admin/utilisateurs?q=91000001", admin)["total"] == 1, "recherche par numero")
check(call("GET", "/api/admin/utilisateurs?q=maconnerie", admin)["total"] == 3, "recherche par metier")
aicha = call("GET", "/api/admin/utilisateurs?q=aicha", admin)["elements"][0]
check(aicha["devis"] == 1 and aicha["chantiers"] == 1 and aicha["soldeFcfa"] > 0, "activite de l'artisane")

f = call("GET", f"/api/admin/utilisateurs/{aicha['id']}", admin)
check(f["profil"]["corpsDeMetier"] == "Maconnerie" and len(f["devis"]) >= 2 and len(f["chantiers"]) == 1
      and len(f["documents"]) == 1 and f["argent"]["recuFcfa"] > 0 and len(f["conversations"]) >= 2
      and len(f["reclamations"]) == 2, "fiche complete de l'artisane")
fc = call("GET", f"/api/admin/utilisateurs/{moussa['id']}", admin)
check(len(fc["projets"]) == 2 and len(fc["propositions"]) == 1 and fc["argent"]["payeFcfa"] == 14500000, "fiche complete du client")

# ------------------------------------------------------------------ actions sur les comptes
call("PATCH", f"/api/admin/utilisateurs/{aicha['id']}/profil", admin, {"champs": {"zoneIntervention": "Niamey, Kollo"}})
call("PATCH", f"/api/admin/utilisateurs/{aicha['id']}/profil", admin, {"champs": {"nomBoutique": "x"}}, expect=400)
check(call("GET", f"/api/admin/utilisateurs/{aicha['id']}", admin)["profil"]["zoneIntervention"] == "Niamey, Kollo", "profil corrige")

call("PATCH", f"/api/admin/utilisateurs/{moussa['id']}/statut", admin, {"actif": False}, expect=400)
call("PATCH", f"/api/admin/utilisateurs/{moussa['id']}/statut", admin, {"actif": False, "motif": "Faux projets"})
r = call("GET", "/api/compte/moi", client, expect=401)
check(isinstance(r, dict) and r.get("erreur") == "COMPTE_SUSPENDU", "jeton refuse des la suspension")
login("+22791000001", expect=403)
check(call("GET", "/api/admin/utilisateurs?actif=false", admin)["total"] == 1, "filtre comptes suspendus")
call("PATCH", f"/api/admin/utilisateurs/{moussa['id']}/statut", admin, {"actif": True})
client = login("+22791000001")
call("GET", "/api/compte/moi", client)

tmp = call("POST", f"/api/admin/utilisateurs/{moussa['id']}/mot-de-passe-temporaire", admin)
login("+22791000001", expect=401)
client = login("+22791000001", tmp["motDePasseTemporaire"])
check(client is not None, "connexion avec le mot de passe temporaire")

call("PATCH", f"/api/admin/utilisateurs/{moussa['id']}/verification", admin,
     {"niveau": "NIVEAU_3_PIECE_IDENTITE", "motif": "CNI vue en agence"})
call("POST", f"/api/admin/utilisateurs/{moussa['id']}/message", admin, {"titre": "Bienvenue", "message": "Merci de tester Gida Jari"}, expect=204)
check(any(n["contenu"] == "Merci de tester Gida Jari" for n in call("GET", "/api/compte/notifications", client)), "message de l'equipe recu")
hist = call("GET", f"/api/admin/utilisateurs/{moussa['id']}", admin)["historiqueAdmin"]
check({"COMPTE_SUSPENDU", "COMPTE_REACTIVE", "MOT_DE_PASSE_REINITIALISE", "VERIFICATION_MODIFIEE", "MESSAGE_EQUIPE"}
      <= {h["action"] for h in hist}, "historique des actions de l'equipe sur le compte")

# ------------------------------------------------------------------ contenu
projets = call("GET", "/api/admin/projets?q=cloture", admin)["elements"]
pc = projets[0]["id"]
call("PUT", f"/api/admin/projets/{pc}", admin, {"titre": "Clôture en parpaings"})
r = call("POST", f"/api/admin/projets/{pc}/retirer", admin, {"motif": "Doublon"})
check(r["statut"] == "RETIRE", "projet retire par l'equipe")
check(call("GET", "/api/admin/projets?etat=RETIRE", admin)["total"] >= 2, "filtre projets retires")
r = call("POST", f"/api/admin/projets/{pc}/remettre-en-ligne", admin)
check(r["statut"] == "PUBLIE", "projet remis en ligne")

devis = call("GET", "/api/admin/devis?statut=CONFIRME", admin)
check(devis["total"] == 1 and devis["elements"][0]["montantTotalFcfa"] == 14500000, "devis visibles par l'equipe")
call("POST", f"/api/admin/devis/{devis['elements'][0]['id']}/retirer", admin, {"motif": "test"}, expect=409)
check(call("GET", "/api/admin/propositions", admin)["total"] == 1, "propositions visibles")

ch = call("GET", "/api/admin/chantiers", admin)["elements"][0]
check(ch["statut"] == "TERMINE", "chantiers visibles")
call("POST", f"/api/admin/chantiers/{ch['id']}/annuler", admin, {"motif": "test"}, expect=409)

prods = call("GET", "/api/admin/produits?q=ciment", admin)["elements"]
call("PATCH", f"/api/admin/produits/{prods[0]['id']}/visibilite", admin, {"visible": False, "motif": "Prix trompeur"})
check(call("GET", "/api/materiaux?q=ciment", art)["total"] == 0, "produit masque invisible des acheteurs")
call("PATCH", f"/api/admin/produits/{prods[0]['id']}/visibilite", admin, {"visible": True})

conv = call("GET", f"/api/admin/utilisateurs/{aicha['id']}", admin)["conversations"][0]
msgs = call("GET", f"/api/admin/conversations/{conv['id']}/messages?motif=controle", admin)
check(len(msgs) >= 1 and msgs[0]["expediteur"]["phone"], "lecture d'une conversation")
check(any(j["action"] == "CONVERSATION_CONSULTEE" for j in call("GET", "/api/admin/journal", admin)), "lecture journalisee")

# ------------------------------------------------------------------ droits
call("GET", "/api/admin/utilisateurs", client, expect=403)
call("GET", f"/api/admin/utilisateurs/{aicha['id']}", art, expect=403)
# Un membre "Lecteur" de l'equipe voit tout mais ne peut rien modifier.
call("POST", "/api/admin/equipe", admin, {"phone": "+22792000002", "nom": "Ibrahim", "role": "LECTEUR"})
lecteur = login("+22792000002")
check(call("GET", "/api/admin/utilisateurs", lecteur)["total"] == 8, "le lecteur voit les utilisateurs")
call("PATCH", f"/api/admin/utilisateurs/{moussa['id']}/statut", lecteur, {"actif": False, "motif": "x"}, expect=403)
call("POST", f"/api/admin/projets/{pc}/retirer", lecteur, {"motif": "x"}, expect=403)
call("PATCH", f"/api/admin/utilisateurs/{moussa['id']}/statut", admin, {"actif": False, "motif": "x"}, expect=200)
call("PATCH", f"/api/admin/utilisateurs/{moussa['id']}/statut", admin, {"actif": True})
lst = call("GET", "/api/admin/utilisateurs?q=ibrahim", admin)["elements"]
call("PATCH", f"/api/admin/utilisateurs/{lst[0]['id']}/statut", admin, {"actif": False, "motif": "x"}, expect=409)

# ------------------------------------------------------------------ historique des verifications
btp = login("+22793000001")
call("POST", "/api/kyc/soumissions", btp, {"niveauVise": "NIVEAU_5_DOCUMENTS_PROFESSIONNELS", "typeDocument": "RCCM",
                                           "documentUrl": "/api/files/rccm.pdf"})
check(any("Kane BTP (entreprise BTP) a envoyé un document à vérifier : RCCM." == n["contenu"] and n["lien"] == "/admin/kyc"
          for n in call("GET", "/api/compte/notifications", admin)), "l'equipe est prevenue d'un document a verifier")
check(not any("document à vérifier" in (n["contenu"] or "") for n in call("GET", "/api/compte/notifications", lecteur)),
      "un membre en consultation seule n'est pas alerte")
h = call("GET", "/api/admin/kyc/historique?statut=EN_ATTENTE", admin)
check(h["page"]["total"] == 1 and h["page"]["elements"][0]["traitePar"] is None and h["parStatut"]["EN_ATTENTE"] == 1,
      "historique : document en attente")
call("PATCH", f"/api/admin/kyc/{h['page']['elements'][0]['id']}/rejeter", admin, {"commentaire": "RCCM illisible"})
h = call("GET", "/api/admin/kyc/historique", admin)
lignes = h["page"]["elements"]
check({l["statut"] for l in lignes} >= {"APPROUVE", "REJETE", "DECISION_EQUIPE"}, "historique : valides, refuses, decisions directes")
check(all(l["traitePar"] and l["traitePar"]["nom"] == "Awa Admin" and l["traiteParRole"] == "SUPER_ADMIN"
          for l in lignes if l["statut"] != "EN_ATTENTE"), "chaque decision indique le membre de l'equipe et son role")
rej = [l for l in lignes if l["statut"] == "REJETE"][0]
check(rej["commentaire"] == "RCCM illisible" and rej["profileType"] == "ENTREPRISE_BTP" and rej["traiteLe"], "refus avec motif et date")
m = h["parMembre"][0]
check(m["membre"]["nom"] == "Awa Admin" and m["approuves"] == 1 and m["refuses"] == 1 and m["decisionsDirectes"] == 1,
      "decisions par membre de l'equipe")
check(call("GET", "/api/admin/kyc/historique?profil=ARTISAN", admin)["page"]["total"] == 1, "filtre par profil")
check(call("GET", f"/api/admin/kyc/historique?traitePar={m['membre']['id']}", admin)["page"]["total"] == 3, "filtre par membre")
check(call("GET", "/api/admin/kyc/historique", lecteur)["page"]["total"] == 3, "le lecteur voit l'historique")
fiche = call("GET", f"/api/admin/utilisateurs/{aicha['id']}", admin)
check(fiche["documents"][0]["traitePar"]["nom"] == "Awa Admin", "fiche utilisateur : qui a valide le document")

print(f"\n{ok_count} verifications OK, {len(fails)} echec(s)")
for x in fails:
    print(" -", x)
sys.exit(1 if fails else 0)
