package mekanism.common.lib.inventory.personalstorage;

import com.mojang.datafixers.util.Pair;
import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.Dynamic;
import com.mojang.serialization.DynamicOps;
import com.mojang.serialization.ListBuilder;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.util.ArrayList;
import java.util.List;
import mekanism.api.IContentsListener;
import mekanism.api.SerializationConstants;
import mekanism.api.inventory.IInventorySlot;
import mekanism.common.Mekanism;
import mekanism.common.lib.UnreadableEntries;
import net.minecraft.util.ExtraCodecs;
import net.neoforged.neoforge.transfer.item.ItemResource;
import org.jspecify.annotations.Nullable;

/// Inventory for Personal Storages when an item. Handled by the Block when placed in world.
public class PersonalStorageItemInventory extends AbstractPersonalStorageItemInventory {

    public static final Codec<PersonalStorageItemInventory> CODEC = new Codec<>() {
        private static final Codec<List<Dynamic<?>>> RAW_LIST = Codec.PASSTHROUGH.listOf();

        @Override
        public <T> DataResult<Pair<PersonalStorageItemInventory, T>> decode(DynamicOps<T> ops, T input) {
            return RAW_LIST.parse(ops, input).map(raw -> Pair.of(new PersonalStorageItemInventory(raw), ops.empty()));
        }

        @Override
        public <T> DataResult<T> encode(PersonalStorageItemInventory inventory, DynamicOps<T> ops, T prefix) {
            ListBuilder<T> builder = ops.listBuilder();
            for (SlotData slotData : inventory.toSlotData()) {
                builder.add(SlotData.CODEC.encodeStart(ops, slotData));
            }
            //After the slots that can be read, so that those have precedence if the slot got used in the meantime
            for (Dynamic<?> slotData : inventory.unreadable) {
                builder.add(slotData.convert(ops).getValue());
            }
            return builder.build(ops.empty());
        }
    };

    /// Slots that can't be read (anymore), the way they are saved
    private final List<Dynamic<?>> unreadable = new ArrayList<>();
    @Nullable
    private IContentsListener parent;

    private PersonalStorageItemInventory(List<Dynamic<?>> loadedData) {
        this.parent = null;
        List<String> errors = new ArrayList<>();
        for (Dynamic<?> raw : loadedData) {
            SlotData slotData = UnreadableEntries.read(SlotData.CODEC, raw, errors::add);
            if (slotData == null) {
                unreadable.add(raw);
            } else if (!slotData.itemType().isEmpty() && slotData.amount() > 0) {
                IInventorySlot slot = getSlotFor(slotData.slot());
                if (slot == null) {
                    errors.add("No room for slot " + slotData.slot());
                    unreadable.add(raw);
                } else {
                    slot.setContents(slotData.itemType(), slotData.amount(), null);
                }
            }
        }
        if (!unreadable.isEmpty()) {
            Mekanism.logger.error("{} of {} slots of a Personal Storage can't be read. They are kept, but can't be accessed until they can be read again. First error: {}",
                  unreadable.size(), loadedData.size(), UnreadableEntries.summary(errors));
        }
    }

    /// @return the slot, or the first empty one if it doesn't exist or is used already, or null if there is none
    @Nullable
    private IInventorySlot getSlotFor(int index) {
        if (index >= 0 && index < slots.size() && slots.get(index).isEmpty()) {
            return slots.get(index);
        }
        for (IInventorySlot slot : slots) {
            if (slot.isEmpty()) {
                return slot;
            }
        }
        return null;
    }

    boolean hasUnreadable() {
        return !unreadable.isEmpty();
    }

    /// @return an inventory with nothing but the slots of this one that can't be read
    PersonalStorageItemInventory onlyUnreadable() {
        PersonalStorageItemInventory inventory = new PersonalStorageItemInventory(parent);
        inventory.unreadable.addAll(unreadable);
        return inventory;
    }

    PersonalStorageItemInventory(@Nullable IContentsListener parent) {
        this.parent = parent;
    }

    protected void setParent(IContentsListener newParent) {
        this.parent = newParent;
    }

    private List<SlotData> toSlotData() {
        List<SlotData> out = new ArrayList<>();
        for (int i = 0; i < slots.size(); i++) {
            IInventorySlot slot = slots.get(i);
            if (!slot.isEmpty()) {
                out.add(new SlotData(i, slot.resource(), slot.amountAsLong()));
            }
        }
        return out;
    }

    @Override
    public void onContentsChanged() {
        //TODO - 26.3: Switch back to this once we make make it so onContentsChanged isn't called for deserialization?
        //Objects.requireNonNull(parent, "Incorrect deserialisation, setParent not called").onContentsChanged();
        if (parent != null) {
            parent.onContentsChanged();
        }
    }

    record SlotData(int slot, ItemResource itemType, long amount) {

        public static Codec<SlotData> CODEC = RecordCodecBuilder.create(instance -> instance.group(
              Codec.INT.fieldOf(SerializationConstants.SLOT).forGetter(SlotData::slot),
              ItemResource.OPTIONAL_CODEC.fieldOf(SerializationConstants.TYPE).forGetter(SlotData::itemType),
              ExtraCodecs.NON_NEGATIVE_LONG.fieldOf(SerializationConstants.AMOUNT).forGetter(SlotData::amount)
        ).apply(instance, SlotData::new));
    }
}
