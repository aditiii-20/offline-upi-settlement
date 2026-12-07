package com.offlineupi.settlement.keys;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

/** Creates the first packet and voucher keys on a fresh database. */
@Component
class KeyBootstrap implements ApplicationRunner {

    private final KeyService keyService;

    KeyBootstrap(KeyService keyService) {
        this.keyService = keyService;
    }

    @Override
    public void run(ApplicationArguments args) {
        keyService.ensureActiveKeys();
    }
}
