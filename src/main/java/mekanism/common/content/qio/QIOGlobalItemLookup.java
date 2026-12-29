package mekanism.common.content.qio;

import com.google.common.collect.BiMap;
import com.google.common.collect.HashBiMap;
import com.mojang.datafixers.util.Pair;
import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.Dynamic;
import com.mojang.serialization.DynamicOps;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import mekanism.api.SerializationConstants;
import mekanism.common.Mekanism;
import mekanism.common.lib.UnreadableEntries;
import net.minecraft.core.UUIDUtil;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;
import net.neoforged.neoforge.transfer.item.ItemResource;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

//TODO - 1.19: Keep track of UUIDs synced to a given player, and clear when they disconnect. How quickly does the memory impact grow for the user to cache them??
// Maybe have the client send a thing like: No I can't cache them for if it only has a certain amount of ram?
// In theory that should drastically cut down the network packet sizes
public class QIOGlobalItemLookup {

    private static QIOGlobalItemLookupDataHandler INSTANCE = new QIOGlobalItemLookupDataHandler();

    public static QIOGlobalItemLookupDataHandler instance() {
        return INSTANCE;
    }

    private QIOGlobalItemLookup() {
    }

    /// Note: This should only be called from the server side
    public static void serverLoad(MinecraftServer server) {
        INSTANCE = server.getDataStorage().computeIfAbsent(TYPE);
    }

    public static void reset() {
        INSTANCE = new QIOGlobalItemLookupDataHandler();
    }

    private static final Logger LOGGER = LoggerFactory.getLogger(QIOGlobalItemLookup.class);
    static final Codec<QIOGlobalItemLookupDataHandler> CODEC = RecordCodecBuilder.create(instance -> instance.group(
          StoredTypes.CODEC.fieldOf(SerializationConstants.ITEMS)
                .forGetter(it -> new StoredTypes(it.itemCache, it.unreadableTypes)),
          Codec.unboundedMap(UUIDUtil.STRING_CODEC, UUIDUtil.CODEC)
                .promotePartial(err -> LOGGER.warn("Some QIO alias data failed to load, unmigrated items may be missing: {}", err))
                .fieldOf(SerializationConstants.ALIASES)
                .forGetter(it -> it.mergedIds)
    ).apply(instance, QIOGlobalItemLookupDataHandler::new));
    static final SavedDataType<QIOGlobalItemLookupDataHandler> TYPE = new SavedDataType<>(
          Mekanism.rl("qio_type_cache"),
          QIOGlobalItemLookupDataHandler::new,
          CODEC
    );

    /// @param readable   Types by id
    /// @param unreadable Types that can't be read (anymore), the way they are saved. We don't know what they are, but as long as we and the drives keep them, they are there
    ///                   again if whatever is missing comes back.
    private record StoredTypes(Map<UUID, ItemResource> readable, Map<String, Dynamic<?>> unreadable) {

        private static final Codec<StoredTypes> CODEC = new Codec<>() {
            @Override
            public <T> DataResult<Pair<StoredTypes, T>> decode(DynamicOps<T> ops, T input) {
                StoredTypes types = new StoredTypes(new LinkedHashMap<>(), new LinkedHashMap<>());
                List<String> errors = new ArrayList<>();
                return UnreadableEntries.readMap(ops, input, ItemResource.CODEC, types.readable, types.unreadable, errors::add).map(_ -> {
                    if (!types.unreadable.isEmpty()) {
                        LOGGER.error("{} of {} item types stored in the QIO can't be read. They and their amounts in the drives are kept, but can't be accessed until they can be read again. First error: {}. Ids: {}",
                              types.unreadable.size(), types.unreadable.size() + types.readable.size(), UnreadableEntries.summary(errors), types.unreadable.keySet());
                    }
                    return Pair.of(types, ops.empty());
                });
            }

            @Override
            public <T> DataResult<T> encode(StoredTypes types, DynamicOps<T> ops, T prefix) {
                return UnreadableEntries.writeMap(ops, ItemResource.CODEC, types.readable, types.unreadable);
            }
        };
    }

    public static class QIOGlobalItemLookupDataHandler extends SavedData {

        //TODO - 1.19: Do we need to worry about synchronization for this map?
        //keep track of a UUID for each hashed item. Note every hashed item in this can be assumed to be serializable
        // we only don't store them as such for the generic so that we don't have to create extra objects for purposes
        // of getting the uuid for a given item type
        private final BiMap<UUID, ItemResource> itemCache = HashBiMap.create();
        /// Map of "No longer valid" -> "New Id"
        private final Map<UUID, UUID> mergedIds;
        /// Types that couldn't be read, see StoredTypes
        private final Map<String, Dynamic<?>> unreadableTypes;
        /// Ids found in a drive that we have no type for, to only log them once
        private final Set<UUID> reportedUnknown = new HashSet<>();

        private QIOGlobalItemLookupDataHandler() {
            unreadableTypes = Collections.emptyMap();
            mergedIds = Collections.emptyMap();
        }

        private QIOGlobalItemLookupDataHandler(StoredTypes storedTypes, Map<UUID, UUID> loadedAliases) {
            Map<UUID, ItemResource> loadedData = storedTypes.readable();
            unreadableTypes = storedTypes.unreadable();
            Map<UUID, UUID> aliases = new HashMap<>(loadedAliases);//make it mutable
            loadedData.forEach((uuid, item) -> {
                try {
                    itemCache.put(uuid, item);
                } catch (IllegalArgumentException e) {
                    UUID winningId = itemCache.inverse().get(item);
                    if (winningId == null) {
                        Mekanism.logger.error("Failed to resolve conflict for UUID ({}) for item {} with components: {}. Skipping", uuid, item.getItem(),
                              item.getComponentsPatch());
                    } else {
                        Mekanism.logger.warn("Adding alias between UUID ({}) to ({}) for item {} with components: {}", uuid, winningId, item.getItem(),
                              item.getComponentsPatch());
                        //Try to add it as an alias
                        aliases.put(uuid, winningId);
                    }
                }
            });
            if (aliases.isEmpty()) {
                mergedIds = Collections.emptyMap();
            } else {
                mergedIds = aliases;
            }
        }

        public boolean hasAliases() {
            return !mergedIds.isEmpty();
        }

        public UUID getWinningId(UUID uuid) {
            return mergedIds.getOrDefault(uuid, uuid);
        }

        @Nullable
        public UUID getUUIDForType(ItemResource item) {
            return itemCache.inverse().get(item);
        }

        /// @apiNote Only call this with non-raw hashed items
        public UUID getOrTrackUUID(ItemResource item) {
            BiMap<ItemResource, UUID> inverseCache = itemCache.inverse();
            UUID uuid = inverseCache.get(item);
            if (uuid == null) {
                //Calculate and return a new UUID and mark the save data as dirty
                uuid = UUID.randomUUID();
                itemCache.put(uuid, item);
                setDirty();
            }
            return uuid;
        }

        /// Called for ids that are stored in a drive but that we don't know the type of
        void reportUnknown(Set<UUID> ids) {
            int before = reportedUnknown.size();
            reportedUnknown.addAll(ids);
            if (reportedUnknown.size() != before) {
                LOGGER.warn("A QIO drive holds {} item types that are unknown or can't be read. They stay in the drive, but can't be accessed: {}", ids.size(), ids);
            }
        }

        public ItemResource getTypeByUUID(@Nullable UUID uuid) {
            return uuid == null ? ItemResource.EMPTY : itemCache.getOrDefault(uuid, ItemResource.EMPTY);
        }

    }
}