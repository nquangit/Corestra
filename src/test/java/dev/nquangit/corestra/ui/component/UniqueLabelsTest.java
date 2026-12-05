package dev.nquangit.corestra.ui.component;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class UniqueLabelsTest {
    @Test
    void repeatedNamesGetOrdinalsAndUniqueNamesStayPlain() {
        assertEquals(List.of("Login #1", "Admin", "Login #2", "(unnamed)"),
                UniqueLabels.of(Arrays.asList("Login", "Admin", "Login ", null)));
    }
}
