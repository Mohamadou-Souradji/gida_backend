package com.gidajari.service;

import java.text.Collator;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * Listes de valeurs de l'annexe C3 et C3 bis (decision du 7 decembre 2026), servies par l'API
 * depuis une seule source : le web et le mobile n'ecrivent aucune liste en dur (AN-04, PJ-04).
 * Ordre alphabetique francais partout (R-17), "Autre" toujours en dernier.
 * Libelles haoussa proposes : a faire relire par des locuteurs du metier (LG-01).
 */
public final class ListesReference {

    private ListesReference() {
    }

    public record Valeur(String code, String fr, String ha) {}

    public record Listes(List<Valeur> corpsDeMetier, List<Valeur> typesProjet, List<Valeur> specialitesEntreprise,
                         List<Valeur> categoriesFournisseur, List<Valeur> produitsTypes, List<Valeur> secteursOng,
                         List<Valeur> operateurs, List<Valeur> langues) {}

    private static final List<Valeur> METIERS = List.of(
            v("CARRELAGE", "Carrelage", "Mai aikin tayil"),
            v("CHARPENTE_COUVERTURE", "Charpente et couverture", "Mai aikin rufin gida"),
            v("CLIMATISATION_FROID", "Climatisation et froid", "Mai gyaran na'urar sanyaya iska"),
            v("ELECTRICITE", "Électricité du bâtiment", "Mai aikin wutar lantarki"),
            v("ENERGIE_SOLAIRE", "Énergie solaire", "Mai aikin hasken rana"),
            v("ETANCHEITE", "Étanchéité", "Mai hana zubar ruwa"),
            v("FABRICATION_AGGLOS", "Fabrication d'agglos", "Mai buga bulo"),
            v("FERRAILLAGE", "Ferraillage", "Mai aikin ƙarfe"),
            v("FORAGE_PUITS", "Forage et puits", "Mai haƙa rijiya da burtsatse"),
            v("MACONNERIE", "Maçonnerie", "Magini"),
            v("MANOEUVRE", "Main-d'œuvre (manœuvre)", "Lebura"),
            v("MENUISERIE_ALU", "Menuiserie aluminium et vitrerie", "Mai aikin aluminiyam da gilashi"),
            v("MENUISERIE_BOIS", "Menuiserie bois", "Kafinta"),
            v("PEINTURE", "Peinture", "Mai fenti"),
            v("PLATRERIE", "Plâtrerie et faux plafond", "Mai aikin filasta"),
            v("PLOMBERIE", "Plomberie et sanitaire", "Mai aikin famfo"),
            v("SOUDURE", "Soudure et menuiserie métallique", "Mai walda"),
            v("TERRASSEMENT", "Terrassement", "Mai haƙa ƙasa"));

    private static final List<Valeur> TYPES_PROJET = List.of(
            v("AMENAGEMENT", "Aménagement", "Gyaran wuri"),
            v("CONSTRUCTION", "Construction", "Gini"),
            v("FORAGE", "Forage", "Haƙar rijiya"),
            v("GENIE_CIVIL", "Génie civil", "Injiniyancin gine-gine"),
            v("RENOVATION", "Rénovation", "Gyaran gini"),
            v("VOIRIE", "Voirie", "Hanyoyi"));

    public static Listes toutes() {
        return new Listes(
                avecAutre(METIERS, v("AUTRE", "Autre (préciser)", "Wani (a fayyace)")),
                avecAutre(TYPES_PROJET, v("AUTRE", "Autre", "Wani")),
                trier(List.of(v("GENIE_CIVIL", "Génie civil", null), v("GROS_OEUVRE", "Gros œuvre", null),
                        v("HYDRAULIQUE", "Hydraulique", null), v("ROUTES", "Routes", null), v("VRD", "VRD", null))),
                trier(List.of(v("AGGLOS_BRIQUES", "Agglos et briques", null), v("BOIS", "Bois", null),
                        v("CARRELAGE", "Carrelage", null), v("CIMENT", "Ciment", null), v("FER", "Fer", null),
                        v("PEINTURE", "Peinture", null), v("SABLE", "Sable", null))),
                trier(List.of(v("AGGLOS_15", "Agglos creux de 15", null), v("CIMENT_50", "Ciment 50 kg", null),
                        v("FER_8", "Fer de 8", null), v("FER_10", "Fer de 10", null), v("FER_12", "Fer de 12", null),
                        v("GRAVIER", "Gravier", null), v("SABLE", "Sable", null))),
                trier(List.of(v("CONSTRUCTION", "Construction", null), v("EAU", "Eau", null),
                        v("EDUCATION", "Éducation", null), v("SANTE", "Santé", null))),
                trier(List.of(v("AIRTEL_MONEY", "Airtel Money", null), v("AMANA", "AMANA", null), v("NITA", "NITA", null))),
                List.of(v("fr", "Français", "Faransanci"), v("ha", "Haoussa", "Hausa"), v("en", "Anglais", "Turanci")));
    }

    /** Libelle francais d'un code de metier ou de type de projet (le code peut etre deja un libelle). */
    public static String libelle(String code) {
        if (code == null) {
            return null;
        }
        Listes l = toutes();
        for (List<Valeur> liste : List.of(l.corpsDeMetier(), l.typesProjet())) {
            for (Valeur x : liste) {
                if (x.code().equalsIgnoreCase(code)) {
                    return x.fr();
                }
            }
        }
        return code;
    }

    private static Valeur v(String code, String fr, String ha) {
        return new Valeur(code, fr, ha);
    }

    private static List<Valeur> trier(List<Valeur> l) {
        Collator c = Collator.getInstance(Locale.FRENCH);
        c.setStrength(Collator.PRIMARY);
        List<Valeur> r = new ArrayList<>(l);
        r.sort(Comparator.comparing(Valeur::fr, c));
        return r;
    }

    private static List<Valeur> avecAutre(List<Valeur> l, Valeur autre) {
        List<Valeur> r = trier(l);
        r.add(autre);
        return r;
    }
}
