package dev.otectus.mcacrime.crime.type;

import com.google.gson.JsonElement;
import dev.otectus.mcacrime.compat.McaCompat;
import dev.otectus.mcacrime.item.weapon.WeaponDetector;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.TagKey;
import net.minecraft.world.entity.LivingEntity;

import java.util.*;

/** Three-valued predicates. Negating an absent permission or missing victim cannot supply evidence. */
@FunctionalInterface
interface CrimeRuleCondition {
    Boolean test(CrimeRuleContext context);

    static CrimeRuleCondition parse(JsonElement value, int depth, int[] remaining, String trigger) {
        if (depth > 8 || --remaining[0] < 0 || !value.isJsonObject() || value.getAsJsonObject().size() != 1)
            throw new IllegalArgumentException("conditions require one key per node, depth <= 8, total <= 128");
        var field = value.getAsJsonObject().entrySet().iterator().next();
        String key = field.getKey();
        var arg = field.getValue();
        if (key.equals("all") || key.equals("any")) {
            boolean all = key.equals("all");
            List<CrimeRuleCondition> children = new ArrayList<>();
            for (var child : arg.getAsJsonArray()) children.add(parse(child, depth + 1, remaining, trigger));
            if (children.isEmpty()) throw new IllegalArgumentException("empty " + key);
            return c -> {
                boolean unknown = false;
                for (var child : children) {
                    Boolean result = child.test(c);
                    if (result == null) unknown = true;
                    else if (result != all) return !all;
                }
                return unknown ? null : Boolean.valueOf(all);
            };
        }
        if (key.equals("not")) {
            var child = parse(arg, depth + 1, remaining, trigger);
            return c -> {
                Boolean result = child.test(c);
                return result == null ? null : !result;
            };
        }
        if (Set.of("owner", "permitted", "inSettlement", "weapon").contains(key)) {
            if (!arg.getAsJsonPrimitive().isBoolean()) throw new IllegalArgumentException(key + " needs a boolean");
            boolean expected = arg.getAsBoolean();
            if ((key.equals("owner") || key.equals("permitted"))
                    && !Set.of("mcacrime:theft", "mcacrime:lock_tampering").contains(trigger))
                throw new IllegalArgumentException(key + " requires property theft or lock tampering");
            return switch (key) {
                case "owner" -> c -> c.owner() == null ? null : c.owner() == expected;
                case "permitted" -> c -> c.permitted() == null ? null : c.permitted() == expected;
                case "weapon" -> c -> c.item() == null ? null : WeaponDetector.isWeapon(c.item()) == expected;
                default -> c -> c.level().hasChunkAt(c.pos()) ? c.level().isVillage(c.pos()) == expected : null;
            };
        }
        String raw = arg.getAsString();
        if (key.equals("actor") || key.equals("victim")) {
            if (!Set.of("player", "npc", "guard", "villager").contains(raw))
                throw new IllegalArgumentException("Unknown " + key + " class " + raw);
            return c -> {
                if (c.actor() == null && c.actorId() != null) {
                    if (key.equals("victim")) return raw.equals("player");
                    if (raw.equals("npc") || raw.equals("player")) return raw.equals("npc");
                }
                return classify(key.equals("actor") ? c.actor() : c.victim(), raw);
            };
        }
        if (key.equals("jurisdiction")) {
            if (!raw.matches("[a-z0-9_.-]+:[a-z0-9_./-]+/[0-9]+"))
                throw new IllegalArgumentException("jurisdiction must be dimension/villageId");
            return c -> c.jurisdiction() == null ? null
                    : raw.equals(c.jurisdiction().dimension() + "/" + c.jurisdiction().villageId());
        }
        boolean tag = raw.startsWith("#");
        String name = tag ? raw.substring(1) : raw;
        var id = ResourceLocation.tryParse(name);
        if (id == null || !name.contains(":")) throw new IllegalArgumentException("Invalid " + key + " selector " + raw);
        return switch (key) {
            case "block" -> {
                TagKey<net.minecraft.world.level.block.Block> blockTag = TagKey.create(Registries.BLOCK, id);
                yield c -> c.block() == null ? null : tag ? c.block().is(blockTag)
                        : id.equals(BuiltInRegistries.BLOCK.getKey(c.block().getBlock()));
            }
            case "item", "tool" -> {
                TagKey<net.minecraft.world.item.Item> itemTag = TagKey.create(Registries.ITEM, id);
                yield c -> c.item() == null ? null : tag ? c.item().is(itemTag)
                        : id.equals(BuiltInRegistries.ITEM.getKey(c.item().getItem()));
            }
            case "actorEntity", "victimEntity" -> {
                var entityTag = TagKey.create(Registries.ENTITY_TYPE, id);
                yield c -> {
                    var entity = key.equals("actorEntity") ? c.actor() : c.victim();
                    return entity == null ? null : tag ? entity.getType().is(entityTag)
                            : id.equals(BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()));
                };
            }
            case "dimension" -> {
                if (tag) throw new IllegalArgumentException("dimension must be an exact ID");
                yield c -> id.equals(c.level().dimension().location());
            }
            case "biome" -> {
                var biomeTag = TagKey.create(Registries.BIOME, id);
                yield c -> !c.level().hasChunkAt(c.pos()) ? null : tag ? c.level().getBiome(c.pos()).is(biomeTag)
                        : c.level().getBiome(c.pos()).is(id);
            }
            default -> throw new IllegalArgumentException("Unsupported condition " + key);
        };
    }

    private static Boolean classify(LivingEntity entity, String role) {
        if (entity == null) return null;
        return switch (role) {
            case "player" -> entity instanceof ServerPlayer;
            case "guard" -> McaCompat.isGuard(entity);
            case "villager" -> McaCompat.isMcaVillager(entity);
            default -> !(entity instanceof ServerPlayer);
        };
    }
}
