package com.gidajari.service;

import com.gidajari.dto.Fiches;
import com.gidajari.entity.*;
import com.gidajari.entity.enums.*;
import com.gidajari.repository.*;
import org.hibernate.Hibernate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

/**
 * Accueil de chaque profil (plan du 7 decembre 2026, lot C) :
 * AP-01 bienvenue et « Vos premiers pas » ; AP-02 jauge « Profil complet a X % » avec l'astuce du
 * palier (annexe C5) ; AP-03 tableau de bord propre a chaque profil (annexe C6) : trois actions
 * principales et ce qui attend la personne.
 */
@Service
public class AccueilService {

    public record ElementJauge(String libelle, int poids, boolean fait, String lien) {}

    public record Jauge(int pourcentage, int palier, String astuce, boolean complet, List<ElementJauge> elements) {}

    public record Pas(String libelle, String lien, boolean fait) {}

    public record Action(String libelle, String icone, String lien, Long compteur) {}

    public record AFaire(String texte, String lien, String niveau) {}

    public record Accueil(String prenom, String profil, String espace, boolean premierAcces, Jauge jauge,
                          List<Pas> premiersPas, List<Action> actions, List<AFaire> aFaire) {}

    private static final Set<DevisStatus> DEVIS_ACTIFS = EnumSet.of(DevisStatus.ENVOYE, DevisStatus.VU, DevisStatus.ACCEPTE_EN_ATTENTE);
    private static final Set<EscrowStatus> FINIS = EnumSet.of(EscrowStatus.COMPLETED, EscrowStatus.RESOLVED_CLIENT,
            EscrowStatus.RESOLVED_PROVIDER, EscrowStatus.REFUNDED);

    private final ProjetRepository projetRepository;
    private final DevisRepository devisRepository;
    private final PortfolioItemRepository portfolioRepository;
    private final CatalogProduitRepository produitRepository;
    private final AppelOffreRepository appelOffreRepository;
    private final CandidatureAORepository candidatureRepository;
    private final PropositionEtudeRepository propositionRepository;
    private final EscrowTransactionRepository escrowRepository;
    private final ContratRepository contratRepository;
    private final AvenantRepository avenantRepository;
    private final UserRepository userRepository;

    public AccueilService(ProjetRepository projetRepository, DevisRepository devisRepository,
                          PortfolioItemRepository portfolioRepository, CatalogProduitRepository produitRepository,
                          AppelOffreRepository appelOffreRepository, CandidatureAORepository candidatureRepository,
                          PropositionEtudeRepository propositionRepository, EscrowTransactionRepository escrowRepository,
                          ContratRepository contratRepository, AvenantRepository avenantRepository,
                          UserRepository userRepository) {
        this.projetRepository = projetRepository;
        this.devisRepository = devisRepository;
        this.portfolioRepository = portfolioRepository;
        this.produitRepository = produitRepository;
        this.appelOffreRepository = appelOffreRepository;
        this.candidatureRepository = candidatureRepository;
        this.propositionRepository = propositionRepository;
        this.escrowRepository = escrowRepository;
        this.contratRepository = contratRepository;
        this.avenantRepository = avenantRepository;
        this.userRepository = userRepository;
    }

    @Transactional(readOnly = true)
    public Accueil accueil(User u) {
        String base = base(u.getProfileType());
        return new Accueil(prenom(u), u.getProfileType() != null ? u.getProfileType().name() : null, espace(u.getProfileType()),
                u.getAccueilVuLe() == null, jauge(u), premiersPas(u, base), actions(u, base), aFaire(u, base));
    }

    @Transactional
    public void marquerVu(User u) {
        if (u.getAccueilVuLe() == null) {
            u.setAccueilVuLe(Instant.now());
            userRepository.save(u);
        }
    }

    // ================================================================== Jauge (AP-02, annexe C5)

    public Jauge jauge(User u) {
        Object p = Hibernate.unproxy(u);
        String base = base(u.getProfileType());
        String compte = "/compte";
        List<ElementJauge> e = new ArrayList<>();
        e.add(new ElementJauge("Compte activé", 20, true, compte));
        boolean infos = !vide(Fiches.nom(u)) && !vide(u.getPhone()) && !vide(u.getVille()) && !vide(u.getQuartier());
        e.add(new ElementJauge("Nom, téléphone, quartier et ville", 20, infos, compte));
        boolean photo = !vide(u.getPhotoUrl()) || (p instanceof ONGInstitution o && !vide(o.getLogoUrl()));
        e.add(new ElementJauge(estOrganisation(u) ? "Logo" : "Photo de profil", 10, photo, compte));
        e.add(new ElementJauge("Pièce d'identité vérifiée", 20, Fiches.identiteVerifiee(u), "/compte/kyc"));

        List<ElementJauge> metier = new ArrayList<>();
        String profil = base + "/profil";
        long realisations = portfolioRepository.findByProprietaireIdOrderByCreatedAtDesc(u.getId()).stream()
                .filter(x -> !vide(x.getPhotoUrl())).count();
        if (p instanceof ClientParticulier) {
            boolean publie = projetRepository.findByClientIdOrderByCreatedAtDesc(u.getId()).stream()
                    .anyMatch(x -> x.getStatut() != ProjetStatus.BROUILLON && x.getStatut() != ProjetStatus.RETIRE);
            metier.add(new ElementJauge("Ville ou commune", 0, !vide(u.getVille()), compte));
            metier.add(new ElementJauge("Pays de résidence", 0, !vide(u.getPaysResidence()), compte));
            metier.add(new ElementJauge("Premier projet publié", 0, publie, "/client/projets/nouveau"));
        } else if (p instanceof Artisan a) {
            metier.add(new ElementJauge("Corps de métier", 0, !vide(a.getCorpsDeMetier()), profil));
            metier.add(new ElementJauge("Zone de travail", 0, !vide(a.getZoneIntervention()), profil));
            metier.add(new ElementJauge("Disponibilité", 0, a.getDisponibilite() == DisponibiliteStatus.AVAILABLE_NOW, profil));
            metier.add(new ElementJauge("Deux réalisations avec photo", 0, realisations >= 2, "/compte/portfolio"));
        } else if (p instanceof EntrepriseBTP b) {
            metier.add(new ElementJauge("RCCM et NIF", 0, !vide(b.getRccm()) && !vide(b.getNif()), profil));
            metier.add(new ElementJauge("Spécialités", 0, !vide(b.getDomaineActivite()), profil));
            metier.add(new ElementJauge("Effectif", 0, b.getEffectif() != null && b.getEffectif() > 0, profil));
            metier.add(new ElementJauge("Deux références", 0, realisations >= 2, "/compte/portfolio"));
        } else if (p instanceof IngenieurArchitecte i) {
            metier.add(new ElementJauge("Spécialité", 0, !vide(i.getSpecialite()), profil));
            metier.add(new ElementJauge("Numéro d'ordre", 0, !vide(i.getNumeroOrdre()), profil));
            metier.add(new ElementJauge("Honoraires", 0, !vide(i.getGrilleTarifaireJson()), profil));
            metier.add(new ElementJauge("Une réalisation", 0, realisations >= 1, "/compte/portfolio"));
        } else if (p instanceof FournisseurMateriaux f) {
            long produits = produitRepository.findByFournisseurId(u.getId()).stream().filter(CatalogProduit::isActif).count();
            metier.add(new ElementJauge("NIF", 0, !vide(f.getNif()), profil));
            metier.add(new ElementJauge("Zones de livraison", 0, !vide(f.getZonesLivraison()), profil));
            metier.add(new ElementJauge("Cinq produits au catalogue", 0, produits >= 5, base));
        } else if (p instanceof ONGInstitution o) {
            boolean ao = !appelOffreRepository.findByInstitutionIdOrderByCreatedAtDesc(u.getId()).isEmpty();
            metier.add(new ElementJauge("Type de structure", 0, !vide(o.getTypeOrganisation()), profil));
            metier.add(new ElementJauge("Document officiel", 0, !vide(o.getStatutLegal()) || !vide(o.getNifOuRccm()), profil));
            metier.add(new ElementJauge("Premier appel d'offres", 0, ao, base));
        }
        // La partie metier vaut 30 %, repartis sur ses elements (le dernier prend le reste).
        int n = metier.size();
        int part = n == 0 ? 0 : 30 / n;
        for (int i = 0; i < n; i++) {
            ElementJauge m = metier.get(i);
            e.add(new ElementJauge(m.libelle(), i == n - 1 ? 30 - part * (n - 1) : part, m.fait(), m.lien()));
        }
        int pct = e.stream().filter(ElementJauge::fait).mapToInt(ElementJauge::poids).sum();
        if (n == 0) {
            pct = Math.min(100, Math.round(pct * 100f / 70f));
        }
        int palier = pct >= 100 ? 100 : pct >= 80 ? 80 : pct >= 60 ? 60 : pct >= 40 ? 40 : 20;
        return new Jauge(pct, palier, astuce(palier), pct >= 100, e);
    }

    private static String astuce(int palier) {
        return switch (palier) {
            case 100 -> "Profil complet. Merci de votre confiance !";
            case 80 -> "Presque fini ! Ajoutez deux photos de vos travaux pour apparaître en premier dans les recherches.";
            case 60 -> "Plus que deux étapes. Envoyez votre pièce d'identité : c'est elle qui vous permet de recevoir des paiements.";
            case 40 -> "Bravo, vous êtes à 40 %. Ajoutez une photo : un profil avec photo inspire davantage confiance.";
            default -> "Bienvenue ! Votre compte est actif. Ajoutez votre quartier : les clients près de chez vous pourront vous trouver.";
        };
    }

    // ================================================================== Premiers pas (AP-01)

    private List<Pas> premiersPas(User u, String base) {
        Jauge j = jauge(u);
        boolean infos = j.elements().get(1).fait();
        boolean identite = Fiches.identiteVerifiee(u);
        List<Pas> l = new ArrayList<>();
        l.add(new Pas("Ajouter mon quartier et ma ville", "/compte", infos));
        switch (u.getProfileType()) {
            case CLIENT_PARTICULIER -> {
                List<Projet> projets = projetRepository.findByClientIdOrderByCreatedAtDesc(u.getId());
                boolean publie = projets.stream().anyMatch(p -> p.getStatut() != ProjetStatus.BROUILLON);
                boolean devis = projets.stream().anyMatch(p -> !devisRepository.findByProjetIdOrderByCreatedAtDesc(p.getId()).isEmpty());
                l.add(new Pas("Publier mon premier projet", "/client/projets/nouveau", publie));
                l.add(new Pas("Recevoir et comparer des devis", "/client", devis));
                l.add(new Pas("Faire vérifier ma pièce d'identité", "/compte/kyc", identite));
            }
            case ARTISAN, ENTREPRISE_BTP -> {
                boolean metier = j.elements().stream().skip(4).limit(2).allMatch(ElementJauge::fait);
                long realisations = portfolioRepository.findByProprietaireIdOrderByCreatedAtDesc(u.getId()).size();
                boolean devis = !devisRepository.findByPrestataireIdOrderByCreatedAtDesc(u.getId()).isEmpty();
                l.add(new Pas(u.getProfileType() == ProfileType.ARTISAN ? "Choisir mon métier et ma zone" : "Indiquer RCCM, NIF et spécialités",
                        base + "/profil", metier));
                l.add(new Pas("Ajouter deux réalisations avec photo", "/compte/portfolio", realisations >= 2));
                l.add(new Pas("Faire vérifier ma pièce d'identité", "/compte/kyc", identite));
                l.add(new Pas("Répondre à un projet par un devis", base + "/projets", devis));
            }
            case INGENIEUR_ARCHITECTE -> {
                boolean metier = j.elements().stream().skip(4).limit(2).allMatch(ElementJauge::fait);
                boolean proposition = !propositionRepository.findByExpertId(u.getId()).isEmpty();
                l.add(new Pas("Indiquer ma spécialité et mon numéro d'ordre", base + "/profil", metier));
                l.add(new Pas("Ajouter une réalisation", "/compte/portfolio",
                        !portfolioRepository.findByProprietaireIdOrderByCreatedAtDesc(u.getId()).isEmpty()));
                l.add(new Pas("Faire vérifier ma pièce d'identité", "/compte/kyc", identite));
                l.add(new Pas("Envoyer une première offre", base + "/projets", proposition));
            }
            case FOURNISSEUR_MATERIAUX -> {
                long produits = produitRepository.findByFournisseurId(u.getId()).size();
                l.add(new Pas("Indiquer mes zones de livraison", base + "/profil", j.elements().stream()
                        .anyMatch(x -> x.libelle().equals("Zones de livraison") && x.fait())));
                l.add(new Pas("Mettre cinq produits au catalogue", base, produits >= 5));
                l.add(new Pas("Faire vérifier ma pièce d'identité", "/compte/kyc", identite));
            }
            case ONG_INSTITUTION -> {
                l.add(new Pas("Indiquer le type de structure et le document officiel", base + "/profil",
                        j.elements().stream().skip(4).limit(2).allMatch(ElementJauge::fait)));
                l.add(new Pas("Faire vérifier ma pièce d'identité", "/compte/kyc", identite));
                l.add(new Pas("Publier un premier appel d'offres", base,
                        !appelOffreRepository.findByInstitutionIdOrderByCreatedAtDesc(u.getId()).isEmpty()));
            }
        }
        return l;
    }

    // ================================================================== Tableau de bord (AP-03, annexe C6)

    private List<Action> actions(User u, String base) {
        List<Action> a = new ArrayList<>();
        List<EscrowTransaction> chantiers = escrowRepository.chantiersDe(u.getId());
        long enCours = chantiers.stream().filter(t -> !FINIS.contains(t.getStatut())).count();
        switch (u.getProfileType()) {
            case CLIENT_PARTICULIER -> {
                long devisRecus = projetRepository.findByClientIdOrderByCreatedAtDesc(u.getId()).stream()
                        .filter(p -> p.getStatut() == ProjetStatus.PUBLIE)
                        .mapToLong(p -> devisRepository.findByProjetIdAndStatutIn(p.getId(),
                                EnumSet.of(DevisStatus.ENVOYE, DevisStatus.VU)).size()).sum();
                a.add(new Action("Publier un projet", "plus", "/client/projets/nouveau", null));
                a.add(new Action("Devis reçus", "clipboard", "/client", devisRecus));
                a.add(new Action("Mes chantiers", "hard-hat", "/client/chantiers", enCours));
            }
            case ARTISAN, ENTREPRISE_BTP -> {
                long ouverts = projetRepository.findByPublieTrueOrderByCreatedAtDesc().stream()
                        .filter(p -> p.getStatut() == ProjetStatus.PUBLIE && !p.getClient().getId().equals(u.getId())).count();
                long devis = devisRepository.findByPrestataireIdOrderByCreatedAtDesc(u.getId()).stream()
                        .filter(d -> DEVIS_ACTIFS.contains(d.getStatut())).count();
                boolean artisan = u.getProfileType() == ProfileType.ARTISAN;
                a.add(new Action(artisan ? "Projets près de moi" : "Projets et appels d'offres", "briefcase",
                        artisan ? base + "/projets" : base + "/projets", ouverts));
                a.add(new Action(artisan ? "Mes devis" : "Mes offres", "clipboard", base + "/devis", devis));
                a.add(new Action("Mes chantiers", "hard-hat", base + "/chantiers", enCours));
            }
            case INGENIEUR_ARCHITECTE -> {
                long ouverts = projetRepository.findByPublieTrueOrderByCreatedAtDesc().stream()
                        .filter(p -> p.getStatut() == ProjetStatus.PUBLIE).count();
                long enAttente = propositionRepository.findByExpertId(u.getId()).stream()
                        .filter(p -> p.getStatut() == PropositionEtudeStatus.ENVOYEE).count();
                a.add(new Action("Projets à étudier", "briefcase", base + "/projets", ouverts));
                a.add(new Action("Mes propositions", "file", base, enAttente));
                a.add(new Action("Chantiers suivis", "hard-hat", base + "/chantiers", enCours));
            }
            case FOURNISSEUR_MATERIAUX -> {
                long produits = produitRepository.findByFournisseurId(u.getId()).stream().filter(CatalogProduit::isActif).count();
                a.add(new Action("Mon catalogue", "store", base, produits));
                a.add(new Action("Demandes de prix", "message", "/compte/messagerie", null));
                a.add(new Action("Commandes", "package", "/compte/messagerie", null));
            }
            case ONG_INSTITUTION -> {
                List<AppelOffre> aos = appelOffreRepository.findByInstitutionIdOrderByCreatedAtDesc(u.getId());
                long candidatures = aos.stream().mapToLong(x -> candidatureRepository.findByAppelOffreIdOrderByCreatedAtAsc(x.getId())
                        .stream().filter(c -> c.getStatut() == CandidatureStatus.SOUMISE || c.getStatut() == CandidatureStatus.EN_EVALUATION)
                        .count()).sum();
                long marches = aos.stream().filter(x -> x.getStatut() == AppelOffreStatus.ATTRIBUE).count();
                a.add(new Action("Publier un appel d'offres", "plus", base, null));
                a.add(new Action("Candidatures", "users", base, candidatures));
                a.add(new Action("Marchés en cours", "hard-hat", base, marches));
            }
        }
        return a;
    }

    /** Ce qui attend la personne, en premier (annexe C6, deuxieme colonne). */
    private List<AFaire> aFaire(User u, String base) {
        List<AFaire> l = new ArrayList<>();
        String chantiersBase = u.getProfileType() == ProfileType.INGENIEUR_ARCHITECTE ? base + "/chantiers/" : base + "/chantiers/";
        for (EscrowTransaction t : escrowRepository.chantiersDe(u.getId())) {
            if (FINIS.contains(t.getStatut())) {
                continue;
            }
            String titre = t.getProjet().getTitre();
            String lien = chantiersBase + t.getId();
            boolean client = t.getPayeur().getId().equals(u.getId());
            boolean presta = t.getBeneficiaire().getId().equals(u.getId());
            contratRepository.findByEscrowTransactionId(t.getId()).ifPresent(c -> {
                if (c.getStatut() == ContratStatus.A_SIGNER
                        && ((client && c.getAccepteClientLe() == null) || (presta && c.getAcceptePrestataireLe() == null))) {
                    l.add(new AFaire("Contrat à lire et accepter : " + titre, lien, "urgent"));
                }
                avenantRepository.findByContratIdOrderByNumeroAsc(c.getId()).stream()
                        .filter(a -> a.getStatut() == AvenantStatus.PROPOSE && !a.getProposePar().getId().equals(u.getId()))
                        .forEach(a -> l.add(new AFaire("Avenant à examiner : " + titre, lien, "urgent")));
            });
            for (EscrowMilestone m : t.getMilestones()) {
                Jalon j = m.getJalon();
                if (j == null || m.isAvance()) {
                    continue;
                }
                if (client && j.getStatut() == JalonStatus.SOUMIS) {
                    l.add(new AFaire("Étape à valider : " + j.getLibelle() + " (" + titre + ")", lien, "urgent"));
                }
                if (!client && !presta && j.getStatut() == JalonStatus.SOUMIS) {
                    l.add(new AFaire("Étape à examiner : " + j.getLibelle() + " (" + titre + ")", lien, "normal"));
                }
                if (presta && m.isDepose() && (j.getStatut() == JalonStatus.A_FAIRE || j.getStatut() == JalonStatus.REJETE)) {
                    l.add(new AFaire((j.getStatut() == JalonStatus.REJETE ? "Correction demandée : " : "Étape à prouver : ")
                            + j.getLibelle() + " (" + titre + ")", lien, j.getStatut() == JalonStatus.REJETE ? "urgent" : "normal"));
                }
            }
            if (client && t.getMilestones().stream().noneMatch(EscrowMilestone::isDepose)
                    && contratRepository.findByEscrowTransactionId(t.getId()).map(c -> c.getStatut() == ContratStatus.SIGNE).orElse(true)) {
                l.add(new AFaire("Déposer l'argent de la première étape : " + titre, lien, "normal"));
            }
        }
        Object p = Hibernate.unproxy(u);
        switch (u.getProfileType()) {
            case CLIENT_PARTICULIER -> projetRepository.findByClientIdOrderByCreatedAtDesc(u.getId()).stream()
                    .filter(x -> x.getStatut() == ProjetStatus.PUBLIE)
                    .forEach(x -> {
                        long n = devisRepository.findByProjetIdAndStatutIn(x.getId(), EnumSet.of(DevisStatus.ENVOYE)).size();
                        if (n > 0) {
                            l.add(new AFaire(n + " nouveau(x) devis pour " + x.getTitre(), "/client/projets/" + x.getId(), "normal"));
                        }
                    });
            case ARTISAN, ENTREPRISE_BTP -> {
                devisRepository.findByPrestataireIdOrderByCreatedAtDesc(u.getId()).stream()
                        .filter(d -> d.getStatut() == DevisStatus.ACCEPTE_EN_ATTENTE)
                        .forEach(d -> l.add(new AFaire("Devis accepté à confirmer : " + d.getProjet().getTitre(), base + "/devis", "urgent")));
                if (p instanceof Artisan a && a.getDisponibilite() != DisponibiliteStatus.AVAILABLE_NOW) {
                    l.add(new AFaire("Vous êtes indiqué « Indisponible » : les clients ne peuvent pas vous demander de devis.",
                            base + "/profil", "info"));
                }
            }
            case FOURNISSEUR_MATERIAUX -> produitRepository.findByFournisseurId(u.getId()).stream()
                    .filter(x -> x.isActif() && x.getStockDisponible() != null && x.getStockDisponible() < 10)
                    .forEach(x -> l.add(new AFaire("Stock bas : " + x.getNom() + " (" + x.getStockDisponible() + ")", base, "normal")));
            case ONG_INSTITUTION -> appelOffreRepository.findByInstitutionIdOrderByCreatedAtDesc(u.getId()).forEach(x -> {
                long n = candidatureRepository.findByAppelOffreIdOrderByCreatedAtAsc(x.getId()).stream()
                        .filter(c -> c.getStatut() == CandidatureStatus.SOUMISE).count();
                if (n > 0) {
                    l.add(new AFaire(n + " candidature(s) à évaluer : " + x.getTitre(), base, "normal"));
                }
            });
            default -> { }
        }
        return l;
    }

    // ================================================================== Outils

    static String base(ProfileType p) {
        if (p == null) {
            return "/compte";
        }
        return switch (p) {
            case CLIENT_PARTICULIER -> "/client";
            case ARTISAN -> "/artisan";
            case ENTREPRISE_BTP -> "/entreprise-btp";
            case INGENIEUR_ARCHITECTE -> "/expert";
            case FOURNISSEUR_MATERIAUX -> "/fournisseur";
            case ONG_INSTITUTION -> "/ong";
        };
    }

    public static String espaceDe(ProfileType p) {
        return espace(p);
    }

    static String espace(ProfileType p) {
        if (p == null) {
            return "Mon espace";
        }
        return switch (p) {
            case CLIENT_PARTICULIER -> "Espace Client";
            case ARTISAN -> "Espace Artisan";
            case ENTREPRISE_BTP -> "Espace Entreprise";
            case INGENIEUR_ARCHITECTE -> "Espace Ingénieur";
            case FOURNISSEUR_MATERIAUX -> "Espace Fournisseur";
            case ONG_INSTITUTION -> "Espace ONG";
        };
    }

    private static boolean estOrganisation(User u) {
        return u.getProfileType() == ProfileType.ENTREPRISE_BTP || u.getProfileType() == ProfileType.ONG_INSTITUTION
                || u.getProfileType() == ProfileType.FOURNISSEUR_MATERIAUX;
    }

    private static String prenom(User u) {
        Object c = Hibernate.unproxy(u);
        String p = null;
        if (c instanceof ClientParticulier cp) {
            p = cp.getPrenom();
        } else if (c instanceof Artisan a) {
            p = a.getPrenom();
        } else if (c instanceof IngenieurArchitecte i) {
            p = i.getPrenom();
        }
        return vide(p) ? Fiches.nom(u) : p.trim();
    }

    private static boolean vide(String s) {
        return s == null || s.isBlank();
    }
}
