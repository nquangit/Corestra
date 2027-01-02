package dev.nquangit.corestra.auth;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** The group of an Auth Profile: kept by every copy, absent in older projects, never on Anonymous. */
class AuthProfileGroupTest {
    private final ObjectMapper json = new ObjectMapper();

    private static AuthProfile maker() {
        return new AuthProfile("m", "maker", "MAKER", "p", Map.of("password", "pw"), AuthState.empty(), true).withGroup("  GLOBEX   Ltd ");
    }

    @Test void survivesAStoreAndEveryCopy() throws Exception {
        AuthProfile stored = json.readValue(json.writeValueAsString(maker()), AuthProfile.class);
        assertEquals(maker(), stored);
        assertEquals("GLOBEX Ltd", stored.group());
        for (AuthProfile copy : new AuthProfile[]{stored.withState(AuthState.empty()), stored.withEnabled(false), stored.withArchived(true),
                stored.withName("x"), stored.withCredentials(Map.of())}) assertEquals("GLOBEX Ltd", copy.group());
        assertNotEquals(stored, stored.withGroup(""));
    }

    @Test void aProjectWithoutGroupsReadsAndWritesAsBefore() throws Exception {
        String old = json.writeValueAsString(maker().withGroup(""));
        assertFalse(old.contains("\"group\""), old);
        assertEquals("", json.readValue(old, AuthProfile.class).group());
        assertEquals("maker", maker().withGroup(null).label());
    }

    @Test void theLabelNamesTheGroupOnceAndAnonymousHasNone() {
        assertEquals("maker · GLOBEX Ltd", maker().label());
        assertEquals("maker GLOBEX Ltd", maker().withName("maker GLOBEX Ltd").label());
        assertEquals("maker · MA", maker().withGroup("MA").label(), "letters inside the name do not name the group");
        assertEquals("", AuthProfile.anonymous("a", "Anonymous", "p").withGroup("ACME").group());
    }
}
