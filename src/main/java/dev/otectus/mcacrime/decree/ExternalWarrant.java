package dev.otectus.mcacrime.decree;

import net.minecraft.nbt.CompoundTag;
import org.jetbrains.annotations.Nullable;

import java.util.Objects;
import java.util.UUID;

/**
 * What makes a decree an external fiscal warrant (0.8.2, {@code api/FiscalEnforcementApi} contract 1): the authority
 * that asked for it, that authority's own warrant and case, the operation that created it, and the custody it permits.
 *
 * <p>An external warrant is enforced through the decree machinery (guard challenge, arrest, sentence binding), but its
 * standing comes from its registered authority rather than from MCA Capitals, a guard can never settle it with a fine,
 * and its custody term is the one the authority set. It is stored apart from royal decrees, so an older MCA: Crime never
 * reads one as a royal decree.
 *
 * @param authority      the authority's namespace (also the receipt consumer), e.g. {@code mcakingdoms}
 * @param warrant        the authority's own warrant id (shared by the decrees of every village the warrant covers)
 * @param operation      the request's operation id (idempotency key)
 * @param realm          the authority's polity id, for its own correlation
 * @param caseId         the authority's case id
 * @param authorityName  a display name for guards' lines ("the Realm of Avon")
 * @param basis          a closed reason id ({@code unpaid_taxes}, {@code civil_debt})
 * @param custodyTicks   the custody term an arrest on this warrant carries
 * @param seizureAllowed whether the authority may seize from the detainee during custody (it does so itself)
 */
public record ExternalWarrant(String authority, UUID warrant, UUID operation, UUID realm, UUID caseId, String authorityName,
                              String basis, long custodyTicks, boolean seizureAllowed) {
    public ExternalWarrant {
        Objects.requireNonNull(authority, "authority");
        Objects.requireNonNull(warrant, "warrant");
        Objects.requireNonNull(operation, "operation");
        Objects.requireNonNull(realm, "realm");
        Objects.requireNonNull(caseId, "caseId");
        authorityName = authorityName == null ? "" : authorityName.length() > 64 ? authorityName.substring(0, 64) : authorityName;
        basis = basis == null || !basis.matches("[a-z_]{1,32}") ? "unpaid_taxes" : basis;
        custodyTicks = Math.max(1L, custodyTicks);
    }

    public CompoundTag save() {
        CompoundTag tag = new CompoundTag();
        tag.putString("authority", authority);
        tag.putUUID("warrant", warrant);
        tag.putUUID("operation", operation);
        tag.putUUID("realm", realm);
        tag.putUUID("case", caseId);
        tag.putString("authorityName", authorityName);
        tag.putString("basis", basis);
        tag.putLong("custodyTicks", custodyTicks);
        tag.putBoolean("seizureAllowed", seizureAllowed);
        return tag;
    }

    @Nullable
    public static ExternalWarrant load(@Nullable CompoundTag tag) {
        if (tag == null || tag.isEmpty() || !tag.hasUUID("warrant") || !tag.hasUUID("operation") || !tag.hasUUID("realm") || !tag.hasUUID("case")) {
            return null;
        }
        try {
            return new ExternalWarrant(tag.getString("authority"), tag.getUUID("warrant"), tag.getUUID("operation"), tag.getUUID("realm"),
                    tag.getUUID("case"), tag.getString("authorityName"), tag.getString("basis"), tag.getLong("custodyTicks"),
                    tag.getBoolean("seizureAllowed"));
        } catch (RuntimeException malformed) {
            return null;
        }
    }
}
