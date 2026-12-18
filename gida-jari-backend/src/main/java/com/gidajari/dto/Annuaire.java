package com.gidajari.dto;

import com.gidajari.entity.CatalogProduit;
import com.gidajari.entity.PortfolioItem;

import java.util.List;

/** Vues de "Trouver un prestataire" (RG-44, RG-45) et de l'onglet "Materiaux" (RG-36). */
public final class Annuaire {

    private Annuaire() {
    }

    /** Liste par pages de 20 avec "Voir plus" (RG-43). */
    public record Page<T>(List<T> elements, int page, int taille, long total, boolean voirPlus) {
        public static <T> Page<T> de(List<T> tout, int page, int taille) {
            int p = Math.max(page, 0), t = Math.min(Math.max(taille, 1), 50);
            int debut = Math.min(p * t, tout.size());
            int fin = Math.min(debut + t, tout.size());
            return new Page<>(tout.subList(debut, fin), p, t, tout.size(), fin < tout.size());
        }
    }

    /** Un avis affiche sur la fiche publique. */
    public record Avis(String auteur, Double note, String commentaire, java.time.Instant date) {}

    /** Fiche publique d'un professionnel (RG-45) : jamais de telephone (RG-34). */
    public record FichePublique(Fiches.CartePrestataire carte, String presentation, Long tarifJournalierFcfa,
                                Integer effectif, List<PortfolioItem> vitrine, List<Avis> avis,
                                String responsable) {}

    /** Un produit tel que le voit un acheteur. */
    public record Produit(String id, String nom, String categorie, String unite, Long prixUnitaireFcfa,
                          boolean disponible, String photoUrl, String fournisseurId, String fournisseurNom,
                          String zonesLivraison, Long fraisLivraisonFcfa, List<String> badges) {
        public static Produit de(CatalogProduit p) {
            var f = p.getFournisseur();
            return new Produit(p.getId(), p.getNom(), p.getCategorie(), p.getUnite(), p.getPrixUnitaireFcfa(),
                    p.estDisponible(), p.getPhotoUrl(), f.getId(), Fiches.nom(f), f.getZonesLivraison(),
                    f.getFraisLivraisonFcfa(), Fiches.badges(f));
        }
    }

    /** Fiche d'un fournisseur (RG-36) avec ses produits visibles. */
    public record FicheFournisseur(String id, String nom, String categories, String zonesLivraison,
                                   Long fraisLivraisonFcfa, List<String> badges, List<Produit> produits) {}
}
