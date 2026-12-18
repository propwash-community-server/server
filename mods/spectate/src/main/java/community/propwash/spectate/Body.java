package community.propwash.spectate;

import community.propwash.spectate.mixin.MannequinInvoker;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.decoration.Mannequin;
import net.minecraft.world.item.component.ResolvableProfile;

/**
 * What others see where a spectating staff member was: a mannequin with their skin, name and what they wear, and
 * nothing that tells it from them standing still. Never saved, so a crash can't leave one behind.
 */
final class Body extends Mannequin {
    /** Not there for now: whose it is, is vanished. */
    boolean hidden;

    private Body(ServerLevel level) {
        super(EntityTypes.MANNEQUIN, level);
    }

    static Body of(ServerPlayer player, ServerLevel level, Home home) {
        Body body = new Body(level);
        body.snapTo(home.pos().x, home.pos().y, home.pos().z, home.yaw(), home.pitch());
        body.setYHeadRot(home.yaw());
        body.setYBodyRot(home.yaw());
        MannequinInvoker set = (MannequinInvoker) (Mannequin) body;
        set.spectate$setProfile(ResolvableProfile.createResolved(player.getGameProfile()));
        set.spectate$setImmovable(true);
        set.spectate$setHideDescription(true);
        body.setCustomName(player.getDisplayName());
        body.setCustomNameVisible(true);
        body.setMainArm(player.getMainArm());
        body.getEntityData().set(DATA_PLAYER_MODE_CUSTOMISATION, player.getEntityData().get(DATA_PLAYER_MODE_CUSTOMISATION));
        for (EquipmentSlot slot : EquipmentSlot.values()) {
            if (body.canUseSlot(slot)) {
                body.setItemSlot(slot, player.getItemBySlot(slot).copy());
            }
        }
        // /small and /big.
        AttributeInstance scale = body.getAttribute(Attributes.SCALE);
        if (scale != null) {
            scale.setBaseValue(player.getAttributeValue(Attributes.SCALE));
        }
        body.setNoGravity(true);
        body.setSilent(true);
        return body;
    }

    /** The same again, for when its chunk was unloaded (which loses it) and is back. */
    Body again() {
        Body body = new Body((ServerLevel) level());
        body.snapTo(position(), getYRot(), getXRot());
        body.setYHeadRot(getYRot());
        body.setYBodyRot(getYRot());
        MannequinInvoker set = (MannequinInvoker) (Mannequin) body;
        set.spectate$setProfile(getProfile());
        set.spectate$setImmovable(true);
        set.spectate$setHideDescription(true);
        body.setCustomName(getCustomName());
        body.setCustomNameVisible(true);
        body.setMainArm(getMainArm());
        body.getEntityData().set(DATA_PLAYER_MODE_CUSTOMISATION, getEntityData().get(DATA_PLAYER_MODE_CUSTOMISATION));
        for (EquipmentSlot slot : EquipmentSlot.values()) {
            if (body.canUseSlot(slot)) {
                body.setItemSlot(slot, getItemBySlot(slot).copy());
            }
        }
        AttributeInstance scale = body.getAttribute(Attributes.SCALE);
        if (scale != null) {
            scale.setBaseValue(getAttributeValue(Attributes.SCALE));
        }
        body.setNoGravity(true);
        body.setSilent(true);
        return body;
    }

    @Override
    public boolean shouldBeSaved() {
        return false;
    }

    @Override
    public boolean hurtServer(ServerLevel level, DamageSource source, float amount) {
        return false;
    }
}
