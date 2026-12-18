"""
Rapport de tests du 9 decembre 2026 (equipe technique) : rejoue les 4 profils testes
(fournisseur, client, entreprise BTP, ONG avec droits d'administration), verifie la correction
des anomalies A1 a A14, puis teste ce que le rapport laisse « a tester » (partie 9) :
acceptation d'un devis, depot, validation d'une etape avec position GPS, refus d'un document,
lecture des candidatures par l'ONG, demande de prix au fournisseur, profil Ingenieur.

Prerequis : base PostgreSQL VIDE, backend en mode simulation, GJ_ADMIN_PHONES=+22790000000.
    python scripts/parcours_recette_9dec.py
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


# ------------------------------------------------------------------ les comptes du rapport
ong, ong_id = inscrire("+22790000000", "ONG_INSTITUTION", "safia", "Niandou")        # ONG + droits d'administration
fou, fou_id = inscrire("+22798765434", "FOURNISSEUR_MATERIAUX", "Hamed", "N diaye")
cli, cli_id = inscrire("+22791771531", "CLIENT_PARTICULIER", "Aboubacar", "Issaka")
btp, btp_id = inscrire("+22796135722", "ENTREPRISE_BTP", "Issaka", "Aboubacar")
ing, ing_id = inscrire("+22794000099", "INGENIEUR_ARCHITECTE", "Abdoul-hafiz", "Souleymane")
# un second membre de l'equipe, pour les verifications (A1)
call("POST", "/api/admin/equipe", ong, {"phone": "+22790000001", "nom": "Equipe KYC", "role": "OPERATEUR_KYC"})
kyc, kyc_id = inscrire("+22790000001", "CLIENT_PARTICULIER", "Agent", "Kyc")

# ------------------------------------------------------------------ A13 : raison sociale ET responsable
call("PATCH", "/api/fournisseurs/complete-profile", fou, {"nomBoutique": "Hamed & frere", "nif": "demo-09079878",
     "zonesLivraison": "Niamey, Dosso, Kollo, Makalondi", "categories": "Fer, Ciment"})
moi = call("GET", "/api/compte/moi", fou)
check(moi["nom"] == "Hamed & frere" and moi["nomResponsable"] == "Hamed N diaye", "A13 : raison sociale affichee, responsable garde")

# ------------------------------------------------------------------ A3 : toutes les zones de livraison
call("POST", "/api/fournisseurs/catalogue", fou, {"nom": "Fer de 12 DEMO", "categorie": "FER", "unite": "barre",
     "prixUnitaireFcfa": 4500, "stockDisponible": 300}, expect=[200, 201])
call("POST", "/api/fournisseurs/catalogue", fou, {"nom": "Fer de 8 DEMO", "categorie": "fer", "unite": "barre",
     "prixUnitaireFcfa": 2500, "stockDisponible": 300}, expect=[200, 201])
mat = call("GET", "/api/materiaux?zone=Makalondi", cli)
check(len(mat["elements"]) == 2 and mat["elements"][0]["zonesLivraison"] == "Niamey, Dosso, Kollo, Makalondi",
      "A3 : les 4 zones sont gardees et Makalondi trouve le fournisseur")
# A14
check({p["categorie"] for p in mat["elements"]} == {"Fer"}, "A14 : « fer » et « FER » deviennent « Fer »")

# ------------------------------------------------------------------ A2 : un NIF par compte
r = call("PATCH", "/api/entreprises-btp/complete-profile", btp, {"nomCommercial": "Aboubacar BTP", "nif": "DEMO 09079878"}, expect=409)
check("déjà utilisé" in (r.get("message", "") if isinstance(r, dict) else ""), "A2 : le meme NIF est refuse pour un autre compte")
call("PATCH", "/api/entreprises-btp/complete-profile", btp, {"nomCommercial": "Aboubacar BTP", "nif": "demo-11112222",
     "rccm": "NE-NIM-2026-B-0001", "domaineActivite": "Gros œuvre", "effectif": 12})
call("PATCH", "/api/fournisseurs/complete-profile", fou, {"nif": "demo-09079878"})
check(call("GET", "/api/compte/moi", btp)["nomResponsable"] == "Issaka Aboubacar", "A13 : responsable de l'entreprise")
call("PATCH", "/api/ong-institutions/complete-profile", ong, {"raisonSociale": "ONG Ruwa Lafiya", "nifOuRccm": "NE-NIM-2026-B-0001"}, expect=409)
call("PATCH", "/api/ong-institutions/complete-profile", ong, {"raisonSociale": "ONG Ruwa Lafiya", "nifOuRccm": "ONG-0042",
     "typeOrganisation": "ONG", "statutLegal": "Arrete 2020-12"})

# ------------------------------------------------------------------ A12 : type de document selon le niveau
call("POST", "/api/kyc/soumissions", btp, {"niveauVise": "NIVEAU_5_DOCUMENTS_PROFESSIONNELS", "typeDocument": "Passeport",
     "documentUrl": "/files/p.jpg"}, expect=400)
types = call("GET", "/api/public/types-documents")
check("Passeport" in types["NIVEAU_3_PIECE_IDENTITE"] and "Passeport" not in types["NIVEAU_5_DOCUMENTS_PROFESSIONNELS"],
      "A12 : liste des types par niveau")

# ------------------------------------------------------------------ A1 : pas d'autovalidation
k_ong = call("POST", "/api/kyc/soumissions", ong, {"niveauVise": "NIVEAU_3_PIECE_IDENTITE", "typeDocument": "CNI", "documentUrl": "/files/o.jpg"})
r = call("PATCH", f"/api/admin/kyc/{k_ong['id']}/approuver", ong, {}, expect=403)
check("propres documents" in (r.get("message", "") if isinstance(r, dict) else ""), "A1 : un administrateur ne valide pas ses propres documents")
call("PATCH", f"/api/admin/kyc/{k_ong['id']}/rejeter", ong, {"commentaire": "x"}, expect=403)
call("PATCH", f"/api/admin/utilisateurs/{ong_id}/verification", ong, {"niveau": "NIVEAU_5_DOCUMENTS_PROFESSIONNELS", "motif": "moi"}, expect=[403, 404, 405])
call("PATCH", f"/api/admin/kyc/{k_ong['id']}/approuver", kyc, {})
check(call("GET", "/api/compte/moi", ong)["kycLevel"] == "NIVEAU_3_PIECE_IDENTITE", "A1 : un autre membre de l'equipe valide")

# ------------------------------------------------------------------ A9 : texte du justificatif de domicile ; refus d'un document
k4 = call("POST", "/api/kyc/soumissions", cli, {"niveauVise": "NIVEAU_4_JUSTIFICATIF_DOMICILE", "typeDocument": "Certificat de résidence", "documentUrl": "/files/d.jpg"})
call("PATCH", f"/api/admin/kyc/{k4['id']}/approuver", kyc, {})
check(a_notif(cli, "Votre justificatif de domicile est validé.") and not a_notif(cli, "pièce d'identité est validée"),
      "A9 : la validation du domicile a son propre texte")
k3 = call("POST", "/api/kyc/soumissions", btp, {"niveauVise": "NIVEAU_3_PIECE_IDENTITE", "typeDocument": "Carte d'identité", "documentUrl": "/files/flou.jpg"})
call("PATCH", f"/api/admin/kyc/{k3['id']}/rejeter", kyc, {"commentaire": "Photo floue"})
check(a_notif(btp, "Votre document n'a pas pu être validé : Photo floue.") and
      [s for s in call("GET", "/api/kyc/mes-soumissions", btp) if s["id"] == k3["id"]][0]["statut"] == "REJETE",
      "reste a tester : refus d'un document avec motif")
k3 = call("POST", "/api/kyc/soumissions", btp, {"niveauVise": "NIVEAU_3_PIECE_IDENTITE", "typeDocument": "CNI", "documentUrl": "/files/net.jpg"})
call("PATCH", f"/api/admin/kyc/{k3['id']}/approuver", kyc, {})
# A10 : historique de la fiche
fiche = call("GET", f"/api/admin/utilisateurs/{btp_id}", kyc)
check({"KYC_REJETE", "KYC_APPROUVE"} <= {h["action"] for h in fiche["historiqueAdmin"]}, "A10 : les decisions sur les documents apparaissent dans l'historique")

# ------------------------------------------------------------------ A4 : vitrine visible sur la fiche publique
call("POST", "/api/portfolio", btp, {"titre": "Villa R+1 DEMO", "description": "Goudel", "photoUrl": "/files/villa.jpg"})
f = call("GET", f"/api/prestataires/{btp_id}", cli)
check(f["vitrine"] and f["vitrine"][0]["photoUrl"] == "/files/villa.jpg" and f["responsable"] == "Issaka Aboubacar",
      "A4 : la fiche publique renvoie les photos de la vitrine")

# ------------------------------------------------------------------ A5 : titre du projet dans « Mes devis » ; budget
sql("update users set kyc_level='NIVEAU_3_PIECE_IDENTITE' where id='" + cli_id + "'")
p = call("POST", "/api/clients/projets", cli, {"titre": "Mur de cloture et portail DEMO", "typeProjet": "CONSTRUCTION",
         "ville": "Niamey", "quartier": "Yantala", "delaiSouhaite": "2 mois", "budgetEstimeFcfa": 3650000})
call("POST", f"/api/clients/projets/{p['id']}/publier", cli)
etapes = [{"libelle": "Fondations", "montantFcfa": 1200000, "dureeJours": 10}, {"libelle": "Elevation", "montantFcfa": 1750000, "dureeJours": 15},
          {"libelle": "Portail", "montantFcfa": 1000000, "dureeJours": 7}]
d = call("POST", "/api/devis", btp, {"projetId": p["id"], "etapes": etapes, "delai": "6 semaines", "avanceMainOeuvreFcfa": 700000})
mes = call("GET", "/api/devis/mes-devis", btp)
check(mes[0]["projetTitre"] == "Mur de cloture et portail DEMO", "A5 : « Mes devis » donne le titre du projet")
vue = call("GET", f"/api/devis/{d['id']}", cli)
check(vue["depasseBudgetFcfa"] == 300000, "point a confirmer : devis 300 000 FCFA au-dessus du budget signale")

# ------------------------------------------------------------------ A8 : double envoi d'un message
conv = call("POST", "/api/messagerie/conversations", cli, {"destinataireId": btp_id, "projetId": p["id"]})
check(conv["projetTitre"] == "Mur de cloture et portail DEMO" and {x["nom"] for x in conv["participants"]} == {"Aboubacar Issaka", "Aboubacar BTP"},
      "A7 : la conversation donne le projet et le nom du correspondant")
call("POST", f"/api/messagerie/conversations/{conv['id']}/messages", cli, {"contenu": "Pouvez-vous commencer lundi ?"})
call("POST", f"/api/messagerie/conversations/{conv['id']}/messages", cli, {"contenu": "Pouvez-vous commencer lundi ?"})
msgs = call("GET", f"/api/messagerie/conversations/{conv['id']}/messages", btp)
notifs_msg = [n for n in call("GET", "/api/compte/notifications", btp) if "Pouvez-vous commencer" in (n.get("contenu") or "")]
check(len(msgs) == 1 and len(notifs_msg) == 1, "A8 : un double clic ne cree qu'un message et une notification")

# ------------------------------------------------------------------ reste a tester : acceptation, depot, etape avec GPS
call("POST", f"/api/devis/{d['id']}/accepter", cli)
C = call("POST", f"/api/devis/{d['id']}/confirmer", btp)["escrowTransactionId"]
ch = call("GET", f"/api/chantiers/{C}", cli)
call("POST", f"/api/contrats/{ch['contratId']}/accepter", cli)
call("POST", f"/api/contrats/{ch['contratId']}/accepter", btp)
ch = call("POST", f"/api/chantiers/{C}/simuler-depot", cli, {})
e1 = [e for e in ch["etapes"] if e["numero"] == 1][0]
check(e1["statut"] == "ARGENT_SECURISE" and ch["montantVerseFcfa"] == 700000, "acceptation du devis, contrat, depot : etape 1 ouverte, avance versee")
j = call("POST", "/api/missions/jalons/preuve", btp, {"jalonId": e1["id"], "photoUrl": "/files/fondation.jpg", "latitude": 13.5137, "longitude": 2.1098})
check(j["positionFournie"] is True, "preuve avec position GPS")
call("POST", f"/api/clients/jalons/{e1['id']}/valider", cli)
ch = call("GET", f"/api/chantiers/{C}", btp)
check([e for e in ch["etapes"] if e["numero"] == 1][0]["statut"] == "VERSEE" and a_notif(btp, "versés pour l'étape 1"),
      "validation de l'etape 1 : versee au prestataire et notifiee")

# ------------------------------------------------------------------ reste a tester : candidatures lues par l'ONG
ao = call("POST", "/api/ong-institutions/appels-offres", ong, {"titre": "Ecole de 3 classes DEMO", "cahierDesChargesTexte": "3 classes",
          "dateLimiteDepot": "2027-01-31"})
cand = call("POST", f"/api/entreprises-btp/appels-offres/{ao['id']}/candidatures", btp, {"propositionTechnique": "Equipe de 12",
            "montantPropositionFcfa": 42000000})
lues = call("GET", f"/api/ong-institutions/appels-offres/{ao['id']}/candidatures", ong)
check(len(lues) == 1 and lues[0]["montantPropositionFcfa"] == 42000000, "l'ONG lit les candidatures recues")
call("PATCH", f"/api/ong-institutions/candidatures/{cand['id']}/statut?statut=RETENUE", ong, {})
check(a_notif(btp, "retenu") or a_notif(btp, "Retenue") or a_notif(btp, "retenue"), "candidature retenue notifiee")

# ------------------------------------------------------------------ reste a tester : demande de prix au fournisseur
prod = mat["elements"][0]
conv_f = call("POST", f"/api/materiaux/produits/{prod['id']}/demande-prix", btp, {"quantite": 120, "lieu": "Yantala", "message": "Livraison lundi"})
check(conv_f["id"] and a_notif(fou, "Fer de"), "demande de prix recue par le fournisseur dans la messagerie")

# ------------------------------------------------------------------ reste a tester : profil Ingenieur / Architecte
call("PATCH", "/api/experts/complete-profile", ing, {"specialite": "Architecte", "numeroOrdre": "ONAN-0099"})
pr = call("POST", "/api/experts/propositions", ing, {"projetId": p["id"], "titre": "Suivi de chantier DEMO", "delai": "6 semaines",
          "phases": [{"libelle": "Suivi de chantier", "montantFcfa": 300000, "dureeJours": 42}]}, expect=[200, 201, 409, 400])
if isinstance(pr, dict) and pr.get("id"):
    call("POST", f"/api/experts/propositions/{pr['id']}/envoyer", ing, {})
    props = call("GET", "/api/clients/propositions", cli)
    check(any(x["id"] == pr["id"] and x["montantTotalFcfa"] == 300000 for x in props), "l'ingenieur envoie une offre, le client la voit")
else:
    print("  (projet deja confie : proposition refusee, attendu)")
p2 = call("POST", "/api/clients/projets", cli, {"titre": "Maison F3 DEMO", "typeProjet": "CONSTRUCTION", "ville": "Niamey",
          "delaiSouhaite": "8 mois"})
call("POST", f"/api/clients/projets/{p2['id']}/publier", cli)
pr = call("POST", "/api/experts/propositions", ing, {"projetId": p2["id"], "titre": "Plans F3 DEMO", "delai": "1 mois",
          "phases": [{"libelle": "Esquisse", "montantFcfa": 150000, "dureeJours": 7}, {"libelle": "Avant-projet", "montantFcfa": 250000, "dureeJours": 14}]})
call("POST", f"/api/experts/propositions/{pr['id']}/envoyer", ing, {})
r = call("POST", f"/api/clients/propositions/{pr['id']}/accepter", cli, {})
check(r["statut"] == "ACCEPTEE" and (a_notif(ing, "Plans F3") or a_notif(ing, "Maison F3")), "le client accepte l'offre, l'ingenieur est prevenu")

print()
print(f"{ok_count} verifications OK, {len(fails)} echec(s)")
for f in fails:
    print(" -", f)
raise SystemExit(1 if fails else 0)
