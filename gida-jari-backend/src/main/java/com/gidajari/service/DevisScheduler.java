package com.gidajari.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Toutes les 15 minutes : devis expires (30 jours) et confirmations depassees (48 h, RG-17). */
@Component
@RequiredArgsConstructor
@Slf4j
public class DevisScheduler {

    private final DevisService devisService;

    @Scheduled(cron = "0 */15 * * * *")
    public void tourner() {
        try {
            int expires = devisService.expirer();
            int retards = devisService.confirmationsDepassees();
            if (expires + retards > 0) {
                log.info("Devis : {} expire(s), {} confirmation(s) depassee(s)", expires, retards);
            }
        } catch (Exception e) {
            log.error("Tache des devis en echec : {}", e.getMessage());
        }
    }
}
