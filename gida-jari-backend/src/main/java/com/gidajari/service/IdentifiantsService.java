package com.gidajari.service;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Locale;

/**
 * A2 (rapport de tests du 9/12/2026) : un NIF ou un RCCM ne peut appartenir qu'a un seul compte,
 * quel que soit le profil (entreprise, fournisseur, ONG). Comparaison sans espaces ni casse.
 */
@Service
public class IdentifiantsService {

    private final JdbcTemplate jdbc;

    public IdentifiantsService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public static String normaliser(String v) {
        return v == null ? "" : v.replaceAll("[\\s.\\-/]", "").toUpperCase(Locale.ROOT);
    }

    /** Refuse l'enregistrement si un autre compte utilise deja ce numero. */
    public void exigerUnique(String userId, String valeur, String libelle) {
        String n = normaliser(valeur);
        if (n.isEmpty()) {
            return;
        }
        String norme = "upper(regexp_replace(coalesce(%s, ''), '[[:space:].\\-/]', '', 'g'))";
        List<String> ids = jdbc.queryForList(
                "select id from entreprise_btp where (" + norme.formatted("nif") + " = ? or " + norme.formatted("rccm") + " = ?) and id <> ? "
                        + "union select id from fournisseur_materiaux where " + norme.formatted("nif") + " = ? and id <> ? "
                        + "union select id from ong_institution where " + norme.formatted("nif_ou_rccm") + " = ? and id <> ?",
                String.class, n, n, userId, n, userId, n, userId);
        if (!ids.isEmpty()) {
            throw new IllegalStateException("Ce " + libelle + " est déjà utilisé par un autre compte. Vérifiez le numéro "
                    + "ou contactez l'équipe Gida Jari.");
        }
    }
}
