package com.gidajari.controller;

import com.gidajari.dto.Annuaire;
import com.gidajari.dto.Annuaire.FicheFournisseur;
import com.gidajari.dto.Annuaire.FichePublique;
import com.gidajari.dto.Annuaire.Produit;
import com.gidajari.dto.Fiches;
import com.gidajari.dto.Fiches.CartePrestataire;
import com.gidajari.dto.Requetes.DemandePrixRequest;
import com.gidajari.entity.*;
import com.gidajari.entity.enums.ProfileType;
import com.gidajari.repository.*;
import com.gidajari.security.CurrentUserProvider;
import com.gidajari.service.MessagerieService;
import com.gidajari.service.NotificationService;
import com.gidajari.service.exception.RessourceIntrouvableException;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.hibernate.Hibernate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.text.Normalizer;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.stream.Stream;

/**
 * "Trouver un prestataire" (RG-44 a RG-46, correction de AN-09) et onglet "Materiaux" (RG-36,
 * RG-37, correction de AN-08). Tous les filtres sont appliques cote serveur (RG-40) ; listes par
 * pages de 20 (RG-43). Aucune fiche n'affiche de numero de telephone (RG-34).
 */
@RestController
@RequiredArgsConstructor
public class AnnuaireController {

    private static final String ACHETEURS = "hasAnyRole('CLIENT_PARTICULIER', 'ARTISAN', 'ENTREPRISE_BTP', 'INGENIEUR_ARCHITECTE', 'ONG_INSTITUTION')";

    private final ArtisanRepository artisanRepository;
    private final com.gidajari.service.AccueilService accueilService;
    private final EntrepriseBTPRepository entrepriseRepository;
    private final IngenieurArchitecteRepository ingenieurRepository;
    private final FournisseurMateriauxRepository fournisseurRepository;
    private final CatalogProduitRepository produitRepository;
    private final UserRepository userRepository;
    private final NotationRepository notationRepository;
    private final PortfolioItemRepository portfolioRepository;
    private final MessagerieService messagerieService;
    private final NotificationService notificationService;
    private final CurrentUserProvider currentUserProvider;

    // ------------------------------------------------------------------ Trouver un prestataire

    /**
     * Onglets Ingenieurs, Entreprises, Artisans (type = INGENIEUR_ARCHITECTE, ENTREPRISE_BTP,
     * ARTISAN ; vide = tous). Filtres : metier, zone, verifie (badge "Identite verifiee"),
     * noteMin, disponible. Les indisponibles restent visibles, "Demander un devis" grise (RG-46).
     */
    @GetMapping("/api/prestataires")
    @Transactional(readOnly = true)
    public Annuaire.Page<CartePrestataire> rechercher(@RequestParam(required = false) ProfileType type,
                                                      @RequestParam(required = false) String metier,
                                                      @RequestParam(required = false) String zone,
                                                      @RequestParam(defaultValue = "false") boolean verifie,
                                                      @RequestParam(required = false) Double noteMin,
                                                      @RequestParam(defaultValue = "false") boolean disponible,
                                                      @RequestParam(defaultValue = "0") int page,
                                                      @RequestParam(defaultValue = "20") int taille) {
        Stream<User> pros = Stream.empty();
        if (type == null || type == ProfileType.INGENIEUR_ARCHITECTE) {
            pros = Stream.concat(pros, ingenieurRepository.findAll().stream());
        }
        if (type == null || type == ProfileType.ENTREPRISE_BTP) {
            pros = Stream.concat(pros, entrepriseRepository.findAll().stream());
        }
        if (type == null || type == ProfileType.ARTISAN) {
            pros = Stream.concat(pros, artisanRepository.findAll().stream());
        }
        String m = norm(metier), z = norm(zone);
        java.util.Map<String, Integer> completude = new java.util.HashMap<>();
        List<CartePrestataire> cartes = pros
                .filter(User::isActif)
                .peek(u -> completude.put(u.getId(), accueilService.jauge(u).pourcentage()))
                .map(u -> Fiches.carte(u, notationRepository.countByNotePourIdAndMasqueFalse(u.getId())))
                .filter(c -> m.isEmpty() || norm(c.metier()).contains(m))
                .filter(c -> z.isEmpty() || c.zone() == null || norm(c.zone()).contains(z))
                .filter(c -> !verifie || c.badges().contains(Fiches.IDENTITE_VERIFIEE))
                .filter(c -> noteMin == null || (c.noteMoyenne() != null && c.noteMoyenne() >= noteMin))
                .filter(c -> !disponible || c.peutRecevoirDemande())
                // AP-02 : a disponibilite egale, un profil complet passe devant dans la recherche.
                .sorted(Comparator.comparing(CartePrestataire::peutRecevoirDemande).reversed()
                        .thenComparing(c -> completude.getOrDefault(c.id(), 0) >= 100, Comparator.reverseOrder())
                        .thenComparing(c -> c.badges().size(), Comparator.reverseOrder())
                        .thenComparing(c -> c.noteMoyenne() == null ? 0 : c.noteMoyenne(), Comparator.reverseOrder()))
                .toList();
        return Annuaire.Page.de(cartes, page, taille);
    }

    /** Fiche publique (RG-45) : badges, note et avis, zone, disponibilite, vitrine. */
    @GetMapping("/api/prestataires/{id}")
    @Transactional(readOnly = true)
    public FichePublique fiche(@PathVariable String id) {
        User u = userRepository.findById(id).orElseThrow(() -> new RessourceIntrouvableException("Professionnel introuvable"));
        if (!EnumSet.of(ProfileType.ARTISAN, ProfileType.ENTREPRISE_BTP, ProfileType.INGENIEUR_ARCHITECTE)
                .contains(u.getProfileType()) || !u.isActif()) {
            throw new RessourceIntrouvableException("Professionnel introuvable");
        }
        List<Notation> notes = notationRepository.findByNotePourIdAndMasqueFalseOrderByCreatedAtDesc(id);
        Object c = Hibernate.unproxy(u);
        String presentation = null;
        Long tarif = null;
        Integer effectif = null;
        if (c instanceof Artisan a) {
            tarif = a.getTarifJournalierFcfa();
            presentation = a.getCorpsDeMetier();
        } else if (c instanceof EntrepriseBTP e) {
            effectif = e.getEffectif();
            presentation = e.getDomaineActivite();
        } else if (c instanceof IngenieurArchitecte i) {
            presentation = i.getSpecialite();
        }
        List<Annuaire.Avis> avis = notes.stream().limit(20)
                .map(n -> new Annuaire.Avis(Fiches.prenomInitiale(n.getNotePar()), n.getScoreGlobal(), n.getCommentaire(), n.getCreatedAt()))
                .toList();
        return new FichePublique(Fiches.carte(u, notes.size()), presentation, tarif, effectif,
                portfolioRepository.findByProprietaireIdOrderByCreatedAtDesc(id), avis, u.getNomResponsable());
    }

    // ------------------------------------------------------------------ Materiaux

    /** Produits "Visibles des acheteurs", par produit, categorie et zone de livraison (RG-36). */
    @GetMapping("/api/materiaux")
    @PreAuthorize(ACHETEURS)
    @Transactional(readOnly = true)
    public Annuaire.Page<Produit> materiaux(@RequestParam(required = false) String q,
                                            @RequestParam(required = false) String categorie,
                                            @RequestParam(required = false) String zone,
                                            @RequestParam(defaultValue = "false") boolean disponible,
                                            @RequestParam(defaultValue = "0") int page,
                                            @RequestParam(defaultValue = "20") int taille) {
        String nq = norm(q), nc = norm(categorie), nz = norm(zone);
        List<Produit> produits = produitRepository.findAll().stream()
                .filter(CatalogProduit::isActif)
                .filter(p -> p.getFournisseur().isActif())
                .filter(p -> nq.isEmpty() || norm(p.getNom()).contains(nq) || norm(p.getCategorie()).contains(nq))
                .filter(p -> nc.isEmpty() || norm(p.getCategorie()).contains(nc))
                .filter(p -> nz.isEmpty() || norm(p.getFournisseur().getZonesLivraison()).contains(nz))
                .filter(p -> !disponible || p.estDisponible())
                .sorted(Comparator.comparing(CatalogProduit::estDisponible).reversed()
                        .thenComparing(p -> p.getPrixUnitaireFcfa() == null ? Long.MAX_VALUE : p.getPrixUnitaireFcfa()))
                .map(Produit::de)
                .toList();
        return Annuaire.Page.de(produits, page, taille);
    }

    @GetMapping("/api/materiaux/fournisseurs/{id}")
    @PreAuthorize(ACHETEURS)
    @Transactional(readOnly = true)
    public FicheFournisseur fournisseur(@PathVariable String id) {
        FournisseurMateriaux f = fournisseurRepository.findById(id)
                .orElseThrow(() -> new RessourceIntrouvableException("Fournisseur introuvable"));
        List<Produit> produits = produitRepository.findByFournisseurId(id).stream()
                .filter(CatalogProduit::isActif).map(Produit::de).toList();
        return new FicheFournisseur(f.getId(), Fiches.nom(f), f.getCategories(), f.getZonesLivraison(),
                f.getFraisLivraisonFcfa(), Fiches.badges(f), produits);
    }

    /**
     * "Demander un prix" (RG-37) : produit, quantite, lieu, date souhaitee. La demande part dans la
     * conversation avec le fournisseur, qui repond avec prix, delai et frais de livraison (D-10).
     */
    @PostMapping("/api/materiaux/produits/{id}/demande-prix")
    @PreAuthorize(ACHETEURS)
    @Transactional
    public Conversation demanderPrix(@PathVariable String id, @Valid @RequestBody DemandePrixRequest req) {
        User moi = currentUserProvider.getCurrentUser();
        CatalogProduit p = produitRepository.findById(id)
                .filter(CatalogProduit::isActif)
                .orElseThrow(() -> new RessourceIntrouvableException("Produit introuvable"));
        FournisseurMateriaux f = p.getFournisseur();
        String quantite = quantite(req.quantite()) + (p.getUnite() != null ? " " + p.getUnite() : "");
        StringBuilder texte = new StringBuilder("Demande de prix : ").append(quantite).append(" de ").append(p.getNom())
                .append(", livraison à ").append(req.lieu().trim());
        if (req.dateSouhaitee() != null) {
            texte.append(", pour le ").append(req.dateSouhaitee().format(DateTimeFormatter.ofPattern("dd/MM/yyyy")));
        }
        texte.append(".");
        if (req.message() != null && !req.message().isBlank()) {
            texte.append(" ").append(req.message().trim());
        }
        Conversation c = messagerieService.ouvrir(moi, f, null);
        messagerieService.ajouterAuNomDe(c, moi, texte.toString(), false);
        // C7 "Demande de prix"
        notificationService.notifier(f, "Demande de prix",
                Fiches.nom(moi) + " vous demande un prix pour " + quantite + " " + p.getNom() + ".", "/messagerie/" + c.getId());
        return c;
    }

    // ------------------------------------------------------------------

    private static String quantite(Double q) {
        return q == Math.rint(q) ? String.valueOf(q.longValue()) : String.valueOf(q).replace('.', ',');
    }

    private static String norm(String s) {
        if (s == null) {
            return "";
        }
        return Normalizer.normalize(s, Normalizer.Form.NFD).replaceAll("\\p{M}", "").toLowerCase(Locale.ROOT).trim();
    }
}
