package com.gidajari.service;

import com.gidajari.dto.Fiches;
import com.gidajari.dto.Requetes.JalonRequest;
import com.gidajari.dto.Requetes.ProjetModificationRequest;
import com.gidajari.dto.Requetes.ProjetRequest;
import com.gidajari.dto.Vues.ProjetVue;
import com.gidajari.entity.Conversation;
import com.gidajari.entity.Jalon;
import com.gidajari.entity.Projet;
import com.gidajari.entity.User;
import com.gidajari.entity.enums.KycLevel;
import com.gidajari.entity.enums.ProfileType;
import com.gidajari.entity.enums.ProjetStatus;
import com.gidajari.repository.JalonRepository;
import com.gidajari.repository.NotationRepository;
import com.gidajari.repository.ProjetRepository;
import com.gidajari.repository.UserRepository;
import com.gidajari.service.exception.AccesRefuseException;
import com.gidajari.service.exception.RessourceIntrouvableException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;

/**
 * Service Projet (profil Client) : creation, publication, modification, retrait.
 *
 * Depuis le dossier de mise a jour (RG-11, RG-12) : un projet se decrit sans etape ni montant
 * (les etapes viennent du devis accepte), avec lieu, delai souhaite et 0 a 6 photos ; il se modifie
 * tant qu'aucun devis n'est accepte. Le statut suit B6 : Brouillon, Publie, Prestataire choisi,
 * Termine, Retire.
 */
@Service
@RequiredArgsConstructor
public class ProjetService {

    public static final int PHOTOS_MAX = 6;

    private final ProjetRepository projetRepository;
    private final JalonRepository jalonRepository;
    private final KYCService kycService;
    private final EscrowService escrowService;
    private final DevisService devisService;
    private final MessagerieService messagerieService;
    private final NotificationService notificationService;
    private final UserRepository userRepository;
    private final NotationRepository notationRepository;

    @Transactional
    public Projet creer(User client, ProjetRequest req) {
        Projet p = new Projet();
        p.setClient(client);
        p.setTitre(req.titre().trim());
        p.setDescription(req.description());
        p.setTypeProjet(req.typeProjet());
        p.setVille(vide(req.ville()));
        p.setQuartier(vide(req.quartier()));
        p.setLocalisation(req.localisation() != null && !req.localisation().isBlank()
                ? req.localisation().trim() : lieu(req.ville(), req.quartier()));
        if (p.getLocalisation() == null) {
            throw new IllegalArgumentException("Indiquez la ville ou la commune du projet");
        }
        p.setDelaiSouhaite(vide(req.delaiSouhaite()));
        p.setBudgetEstimeFcfa(req.budgetEstimeFcfa());
        p.setPhotos(photos(req.photos()));
        p.setPublie(false);
        p.setStatut(ProjetStatus.BROUILLON);
        Projet saved = projetRepository.save(p);
        // Ancien parcours : des etapes facultatives peuvent encore etre fournies (RG-11 : jamais exigees).
        if (req.jalons() != null && !req.jalons().isEmpty()) {
            ajouterJalons(saved, req.jalons());
        }
        return saved;
    }

    /**
     * Publier un projet le rend visible aux artisans/entreprises (mise en
     * relation) : regle de gestion n4, niveau KYC minimum requis.
     */
    @Transactional
    public Projet publier(String projetId, User client) {
        Projet p = getProprietaire(projetId, client);
        kycService.exigerNiveau(client, KycLevel.NIVEAU_2_IDENTITE_DECLAREE);
        if (p.getStatut() != ProjetStatus.BROUILLON && p.getStatut() != ProjetStatus.PUBLIE) {
            throw new IllegalStateException("Ce projet ne peut plus être publié");
        }
        p.setPublie(true);
        p.setStatut(ProjetStatus.PUBLIE);
        return projetRepository.save(p);
    }

    /**
     * Bouton "Modifier" (RG-12) : possible tant qu'aucun devis n'est accepte ; les prestataires qui
     * ont deja repondu sont prevenus.
     */
    @Transactional
    public Projet modifier(String projetId, User client, ProjetModificationRequest req) {
        Projet p = getProprietaire(projetId, client);
        if (!EnumSet.of(ProjetStatus.BROUILLON, ProjetStatus.PUBLIE).contains(p.getStatut())
                || devisService.aUnDevisAccepte(projetId)) {
            throw new IllegalStateException("Ce projet ne peut plus être modifié : un devis est accepté");
        }
        if (req.titre() != null && !req.titre().isBlank()) {
            p.setTitre(req.titre().trim());
        }
        if (req.description() != null) {
            p.setDescription(req.description());
        }
        if (req.typeProjet() != null && !req.typeProjet().isBlank()) {
            p.setTypeProjet(req.typeProjet());
        }
        if (req.ville() != null) {
            p.setVille(vide(req.ville()));
        }
        if (req.quartier() != null) {
            p.setQuartier(vide(req.quartier()));
        }
        if (req.ville() != null || req.quartier() != null) {
            String l = lieu(p.getVille(), p.getQuartier());
            if (l != null) {
                p.setLocalisation(l);
            }
        }
        if (req.delaiSouhaite() != null) {
            p.setDelaiSouhaite(vide(req.delaiSouhaite()));
        }
        if (req.budgetEstimeFcfa() != null) {
            p.setBudgetEstimeFcfa(req.budgetEstimeFcfa() > 0 ? req.budgetEstimeFcfa() : null);
        }
        if (req.photos() != null) {
            p.setPhotos(photos(req.photos()));
        }
        p.setModifieLe(Instant.now());
        Projet saved = projetRepository.save(p);
        if (saved.getStatut() == ProjetStatus.PUBLIE) {
            devisService.prevenirModification(saved);
        }
        return saved;
    }

    /** "Retirer le projet" (avec confirmation cote ecran) : seulement avant tout chantier. */
    @Transactional
    public Projet retirer(String projetId, User client) {
        Projet p = getProprietaire(projetId, client);
        if (!EnumSet.of(ProjetStatus.BROUILLON, ProjetStatus.PUBLIE).contains(p.getStatut())
                || escrowService.dernierSequestre(projetId).isPresent()) {
            throw new IllegalStateException("Ce projet a un chantier : il ne peut plus être retiré");
        }
        if (devisService.aUnDevisAccepte(projetId)) {
            throw new IllegalStateException("Un devis est accepté : annulez l'acceptation avant de retirer le projet");
        }
        p.setStatut(ProjetStatus.RETIRE);
        p.setPublie(false);
        p.setModifieLe(Instant.now());
        devisService.cloturerPourRetrait(p);
        return projetRepository.save(p);
    }

    /**
     * "Demander un devis" depuis la fiche d'un professionnel (RG-45, RG-46) : impossible s'il est
     * indisponible. Le message part dans la conversation (projet, deux personnes).
     */
    @Transactional
    public Conversation demanderDevis(String projetId, User client, String prestataireId, String message) {
        Projet p = getProprietaire(projetId, client);
        if (p.getStatut() != ProjetStatus.PUBLIE) {
            throw new IllegalStateException("Publiez le projet avant de demander un devis");
        }
        User pro = userRepository.findById(prestataireId)
                .orElseThrow(() -> new RessourceIntrouvableException("Professionnel introuvable"));
        if (!EnumSet.of(ProfileType.ARTISAN, ProfileType.ENTREPRISE_BTP, ProfileType.INGENIEUR_ARCHITECTE)
                .contains(pro.getProfileType())) {
            throw new IllegalArgumentException("On demande un devis à un artisan, une entreprise ou un ingénieur");
        }
        var carte = Fiches.carte(pro, notationRepository.countByNotePourIdAndMasqueFalse(pro.getId()));
        if (!carte.peutRecevoirDemande()) {
            throw new IllegalStateException(carte.raisonIndisponible());
        }
        Conversation c = messagerieService.ouvrir(client, pro, p);
        String texte = (message != null && !message.isBlank()) ? message.trim()
                : "Bonjour, pouvez-vous m'envoyer un devis pour mon projet « " + p.getTitre() + " » ?";
        messagerieService.ajouterAuNomDe(c, client, texte, false);
        String libelle = pro.getProfileType() == ProfileType.INGENIEUR_ARCHITECTE ? "une proposition d'études" : "un devis";
        notificationService.notifier(pro, "Demande de devis",
                Fiches.prenomInitiale(client) + " vous demande " + libelle + " pour " + p.getTitre() + ".",
                "/projets/" + p.getId());
        return c;
    }

    /** Definition des jalons techniques (ancien parcours ; impossible une fois un prestataire choisi). */
    @Transactional
    public List<Jalon> ajouterJalons(String projetId, User client, List<JalonRequest> jalons) {
        Projet projet = getProprietaire(projetId, client);
        if (escrowService.dernierSequestre(projetId).isPresent()
                || !EnumSet.of(ProjetStatus.BROUILLON, ProjetStatus.PUBLIE).contains(projet.getStatut())) {
            throw new IllegalStateException("Les étapes ne peuvent plus être modifiées : un prestataire est choisi");
        }
        return ajouterJalons(projet, jalons);
    }

    @Transactional
    public void supprimerJalon(String jalonId, User client) {
        Jalon jalon = jalonRepository.findById(jalonId)
                .orElseThrow(() -> new RessourceIntrouvableException("Jalon introuvable: " + jalonId));
        Projet projet = getProprietaire(jalon.idDuProjet(), client);
        if (escrowService.dernierSequestre(projet.getId()).isPresent()) {
            throw new IllegalStateException("Les étapes ne peuvent plus être modifiées : un prestataire est choisi");
        }
        projet.getJalons().remove(jalon);
        jalonRepository.delete(jalon);
    }

    private List<Jalon> ajouterJalons(Projet projet, List<JalonRequest> requetes) {
        int ordre = jalonRepository.findByProjetIdOrderByOrdreAsc(projet.getId()).size();
        List<Jalon> jalons = requetes.stream().map(r -> {
            Jalon j = new Jalon();
            j.setProjet(projet);
            j.setLibelle(r.libelle());
            j.setMontantFcfa(r.montantFcfa());
            return j;
        }).toList();
        for (Jalon j : jalons) {
            j.setOrdre(++ordre);
            projet.getJalons().add(j);
        }
        return jalonRepository.saveAll(jalons);
    }

    public List<ProjetVue> mesProjets(String clientId) {
        return projetRepository.findByClientIdOrderByCreatedAtDesc(clientId).stream()
                .map(p -> new ProjetVue(p, escrowService.dernierSequestre(p.getId()).orElse(null)))
                .toList();
    }

    /**
     * Projets publies et encore sans prestataire (vitrine pour artisans, entreprises, experts),
     * filtres cote serveur par type de travaux et par lieu (RG-13, RG-40). Parametres facultatifs.
     */
    public List<Projet> projetsOuverts(String type, String zone) {
        String t = normaliser(type), z = normaliser(zone);
        return projetRepository.findByPublieTrueOrderByCreatedAtDesc().stream()
                .filter(p -> p.getStatut() == ProjetStatus.PUBLIE)
                .filter(p -> t.isEmpty() || normaliser(p.getTypeProjet()).contains(t))
                .filter(p -> z.isEmpty() || normaliser(p.getLocalisation()).contains(z)
                        || normaliser(p.getVille()).contains(z) || normaliser(p.getQuartier()).contains(z))
                .toList();
    }

    public List<Projet> projetsOuverts() {
        return projetsOuverts(null, null);
    }

    /** Detail d'un projet : visible par son client, son prestataire, ou par tous s'il est publie. */
    public ProjetVue vue(String projetId, User lecteur) {
        Projet p = getProjet(projetId);
        var escrow = escrowService.dernierSequestre(projetId).orElse(null);
        boolean estClient = p.getClient().getId().equals(lecteur.getId());
        boolean estPrestataire = escrow != null && (escrow.getBeneficiaire().getId().equals(lecteur.getId())
                || (escrow.getIngenieurSuivi() != null && escrow.getIngenieurSuivi().getId().equals(lecteur.getId())));
        if (p.getStatut() != ProjetStatus.PUBLIE && !estClient && !estPrestataire) {
            throw new AccesRefuseException("Ce projet n'est pas visible");
        }
        // Le chantier (montants, etapes) ne regarde que ses parties (RG-40).
        return new ProjetVue(p, estClient || estPrestataire ? escrow : null);
    }

    public Projet getProjet(String projetId) {
        return projetRepository.findById(projetId)
                .orElseThrow(() -> new RessourceIntrouvableException("Projet introuvable: " + projetId));
    }

    private Projet getProprietaire(String projetId, User client) {
        Projet p = getProjet(projetId);
        if (!p.getClient().getId().equals(client.getId())) {
            throw new AccesRefuseException("Ce projet appartient à un autre client");
        }
        return p;
    }

    private static String photos(List<String> liste) {
        if (liste == null || liste.isEmpty()) {
            return null;
        }
        List<String> propres = liste.stream().filter(x -> x != null && !x.isBlank()).map(String::trim)
                .filter(x -> !x.contains(",")).distinct().toList();
        if (propres.size() > PHOTOS_MAX) {
            throw new IllegalArgumentException("6 photos au maximum");
        }
        return propres.isEmpty() ? null : String.join(",", propres);
    }

    private static String lieu(String ville, String quartier) {
        String v = vide(ville), q = vide(quartier);
        if (v == null && q == null) {
            return null;
        }
        return v == null ? q : (q == null ? v : v + ", " + q);
    }

    private static String vide(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    private static String normaliser(String s) {
        if (s == null) {
            return "";
        }
        return java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "").toLowerCase(Locale.ROOT).trim();
    }
}
