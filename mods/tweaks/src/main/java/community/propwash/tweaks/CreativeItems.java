package community.propwash.tweaks;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.item.component.ContainerComponent;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.ItemEnchantments;
import it.unimi.dsi.fastutil.objects.Object2IntMap;

/**
 * Items a creative player puts in their inventory (CreativeSlotMixin) come from the client as it
 * likes: saved hotbars and modded clients bring items made elsewhere, with attribute modifiers
 * (scale, damage, speed), enchantments above their maximum, custom potion effects or entity data.
 * These are put back to what the item has normally; the item itself, its name, colours and patterns
 * and other mods' components (Propwash drones) stay. Items inside shulker boxes and bundles too.
 */
public final class CreativeItems {
    /** Components that change what an item does; reset to the item's own when they differ. */
    private static final List<DataComponentType<?>> RESET = List.of(
            DataComponents.ATTRIBUTE_MODIFIERS, DataComponents.UNBREAKABLE, DataComponents.MAX_STACK_SIZE,
            DataComponents.MAX_DAMAGE, DataComponents.MINIMUM_ATTACK_CHARGE, DataComponents.DAMAGE_TYPE,
            DataComponents.CAN_PLACE_ON, DataComponents.CAN_BREAK, DataComponents.FOOD, DataComponents.CONSUMABLE,
            DataComponents.USE_REMAINDER, DataComponents.USE_COOLDOWN, DataComponents.USE_EFFECTS,
            DataComponents.DAMAGE_RESISTANT, DataComponents.TOOL, DataComponents.WEAPON, DataComponents.ATTACK_RANGE,
            DataComponents.EQUIPPABLE, DataComponents.GLIDER, DataComponents.DEATH_PROTECTION,
            DataComponents.BLOCKS_ATTACKS, DataComponents.PIERCING_WEAPON, DataComponents.KINETIC_WEAPON,
            DataComponents.INTANGIBLE_PROJECTILE, DataComponents.CHARGED_PROJECTILES, DataComponents.BLOCK_TRANSFORMER,
            DataComponents.ENTITY_DATA, DataComponents.BUCKET_ENTITY_DATA, DataComponents.BLOCK_ENTITY_DATA,
            DataComponents.CONTAINER_LOOT, DataComponents.LOCK);

    private CreativeItems() {
    }

    /** Cleans the stack in place; what was removed ("attribute_modifiers", "in shulker_box: enchantments"), empty if nothing. */
    public static List<String> clean(ItemStack stack) {
        List<String> removed = new ArrayList<>();
        clean(stack, "", removed);
        return removed;
    }

    private static void clean(ItemStack stack, String where, List<String> removed) {
        if (stack.isEmpty()) {
            return;
        }
        for (DataComponentType<?> type : RESET) {
            if (!Objects.equals(stack.get(type), stack.getPrototype().get(type))) {
                stack.copyFrom(type, stack.getPrototype());
                removed.add(where + name(type));
            }
        }
        capEnchantments(stack, DataComponents.ENCHANTMENTS, where, removed);
        capEnchantments(stack, DataComponents.STORED_ENCHANTMENTS, where, removed);
        PotionContents potion = stack.get(DataComponents.POTION_CONTENTS);
        if (potion != null && !potion.customEffects().isEmpty()) {
            stack.set(DataComponents.POTION_CONTENTS, new PotionContents(potion.potion(), potion.customColor(), List.of(), potion.customName()));
            removed.add(where + "custom potion effects");
        }
        String inside = where + "in " + BuiltInRegistries.ITEM.getKey(stack.getItem()).getPath() + ": ";
        cleanContents(stack, DataComponents.CONTAINER, inside, removed);
        cleanContents(stack, DataComponents.BUNDLE_CONTENTS, inside, removed);
    }

    private static String name(DataComponentType<?> type) {
        return BuiltInRegistries.DATA_COMPONENT_TYPE.getKey(type).getPath();
    }

    private static void capEnchantments(ItemStack stack, DataComponentType<ItemEnchantments> type, String where, List<String> removed) {
        ItemEnchantments enchantments = stack.get(type);
        if (enchantments == null) {
            return;
        }
        ItemEnchantments.Mutable capped = new ItemEnchantments.Mutable(enchantments);
        boolean changed = false;
        for (Object2IntMap.Entry<Holder<Enchantment>> entry : enchantments.entrySet()) {
            int max = entry.getKey().value().getMaxLevel();
            if (entry.getIntValue() > max) {
                capped.set(entry.getKey(), max);
                changed = true;
            }
        }
        if (changed) {
            stack.set(type, capped.toImmutable());
            removed.add(where + name(type) + " above max level");
        }
    }

    private static <T extends ContainerComponent<T>> void cleanContents(ItemStack stack, DataComponentType<T> type, String where, List<String> removed) {
        T contents = stack.get(type);
        if (contents == null) {
            return;
        }
        int before = removed.size();
        List<ItemStack> items = contents.itemCopies().peek(item -> clean(item, where, removed)).toList();
        if (removed.size() > before) {
            stack.set(type, contents.copyWithContents(items.stream()));
        }
    }
}
