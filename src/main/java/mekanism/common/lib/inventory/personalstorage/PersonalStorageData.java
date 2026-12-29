package mekanism.common.lib.inventory.personalstorage;

import com.google.errorprone.annotations.CanIgnoreReturnValue;
import com.mojang.datafixers.util.Pair;
import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.Dynamic;
import com.mojang.serialization.DynamicOps;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import mekanism.api.IContentsListener;
import mekanism.api.inventory.IInventorySlot;
import mekanism.common.Mekanism;
import mekanism.common.lib.UnreadableEntries;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;
import net.neoforged.neoforge.transfer.transaction.TransactionContext;

class PersonalStorageData extends SavedData {
    
    public static final Codec<PersonalStorageData> CODEC = new Codec<>() {
        @Override
        public <T> DataResult<Pair<PersonalStorageData, T>> decode(DynamicOps<T> ops, T input) {
            Map<UUID, PersonalStorageItemInventory> inventories = new HashMap<>();
            Map<String, Dynamic<?>> unreadable = new LinkedHashMap<>();
            List<String> errors = new ArrayList<>();
            return UnreadableEntries.readMap(ops, input, PersonalStorageItemInventory.CODEC, inventories, unreadable, errors::add).map(raw -> {
                if (!unreadable.isEmpty()) {
                    Mekanism.logger.error("{} of {} Personal Storages of a player can't be read. They are kept as saved data. First error: {}. Ids: {}", unreadable.size(),
                          raw.size(), UnreadableEntries.summary(errors), unreadable.keySet());
                }
                return Pair.of(new PersonalStorageData(inventories, unreadable), ops.empty());
            });
        }

        @Override
        public <T> DataResult<T> encode(PersonalStorageData data, DynamicOps<T> ops, T prefix) {
            return UnreadableEntries.writeMap(ops, PersonalStorageItemInventory.CODEC, data.inventoriesById, data.unreadable);
        }
    };

    /// Inventories that can't be read (anymore), the way they are saved
    private final Map<String, Dynamic<?>> unreadable;
    private final Map<UUID, PersonalStorageItemInventory> inventoriesById = new HashMap<>();
    private final IContentsListener contentsListener = this::setDirty;

    PersonalStorageData() {
        this.unreadable = Collections.emptyMap();
    }

    private PersonalStorageData(Map<UUID, PersonalStorageItemInventory> loadedMap, Map<String, Dynamic<?>> unreadable) {
        this.unreadable = unreadable;
        for (Map.Entry<UUID, PersonalStorageItemInventory> entry : loadedMap.entrySet()) {
            PersonalStorageItemInventory value = entry.getValue();
            value.setParent(contentsListener);
            inventoriesById.put(entry.getKey(), value);
        }
    }

    PersonalStorageItemInventory getOrAddInventory(UUID id) {
        return inventoriesById.computeIfAbsent(id, unused -> createInventory());
    }

    @CanIgnoreReturnValue
    PersonalStorageItemInventory addInventory(UUID id, List<IInventorySlot> contents, TransactionContext transaction) {
        PersonalStorageItemInventory inventory = inventoriesById.get(id);
        if (inventory == null) {
            inventory = createInventory();
            inventoriesById.put(id, inventory);
            List<IInventorySlot> inventorySlots = inventory.getContainers();
            for (int i = 0, slots = contents.size(); i < slots; i++) {
                inventorySlots.get(i).copyContents(contents.get(i), transaction);
            }
            setDirty();
        }
        return inventory;
    }

    void removeInventory(UUID id) {
        PersonalStorageItemInventory removed = this.inventoriesById.remove(id);
        if (removed != null) {
            if (removed.hasUnreadable()) {
                //The rest was moved into a block (or was empty), a block has no way to hold these
                inventoriesById.put(id, removed.onlyUnreadable());
                Mekanism.logger.warn("Personal Storage {} was placed or removed, its slots that can't be read stay in the saved data under that id", id);
            }
            setDirty();
        }
    }

    private PersonalStorageItemInventory createInventory() {
        return new PersonalStorageItemInventory(contentsListener);
    }


    public static SavedDataType<PersonalStorageData> createType(UUID id) {
        return new SavedDataType<>(Mekanism.rl("personal_storage/" + id), PersonalStorageData::new, CODEC);
    }
}