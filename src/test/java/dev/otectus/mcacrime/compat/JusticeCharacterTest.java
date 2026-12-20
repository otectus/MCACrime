package dev.otectus.mcacrime.compat;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class JusticeCharacterTest {
    @Test void nativeOfficerIsNotAResidentOrProxy() {
        var person = UUID.randomUUID();
        var body = UUID.randomUUID();
        var guard = new MobCompatibilityBridge.Character(person, body, "SERVICE", "ACTIVE", true);
        assertTrue(guard.officer(body));
        assertFalse(guard.officer(person));
        assertFalse(guard.resident(person));
        assertFalse(guard.resident(body));
        assertFalse(new MobCompatibilityBridge.Character(person, body, "SERVICE", "WAITING", true).officer(body));
        assertFalse(new MobCompatibilityBridge.Character(person, body, "SERVICE", "ACTIVE", false).officer(body));
        assertFalse(new MobCompatibilityBridge.Character(person, body, "HOSTILE", "ACTIVE", true).officer(body));
        var settled = new MobCompatibilityBridge.Character(person, body, "RESIDENT", "RELEASED", false);
        assertTrue(settled.resident(person));
        assertFalse(settled.resident(body));
        assertFalse(settled.officer(body));
    }
}
