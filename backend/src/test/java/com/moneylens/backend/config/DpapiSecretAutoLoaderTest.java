package com.moneylens.backend.config;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;

class DpapiSecretAutoLoaderTest {

    @Test
    void loadIfMissing_executesWithoutExceptions() {
        assertDoesNotThrow(DpapiSecretAutoLoader::loadIfMissing);
    }
}
