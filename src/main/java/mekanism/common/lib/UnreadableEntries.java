package mekanism.common.lib;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.Dynamic;
import com.mojang.serialization.DynamicOps;
import com.mojang.serialization.RecordBuilder;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import org.jspecify.annotations.Nullable;

/// Helpers for saved data that can hold entries that can't be read anymore (the mod that added an item was removed, an item was renamed, one of its components changed).
/// Such an entry must not affect the entries next to it, and is written back the way it was read, so that it is there again once it can be read.
public class UnreadableEntries {

    private static final Codec<Map<String, Dynamic<?>>> RAW_MAP = Codec.unboundedMap(Codec.STRING, Codec.PASSTHROUGH);

    private UnreadableEntries() {
    }

    /// Reads a single entry. An entry that can only be read in part counts as unreadable, as writing back only that part would lose the rest.
    ///
    /// @return the entry, or null if it can't be read
    @Nullable
    public static <TYPE> TYPE read(Codec<TYPE> codec, Dynamic<?> raw, Consumer<String> onError) {
        try {
            DataResult<TYPE> result = codec.parse(raw);
            if (result.isSuccess()) {
                return result.getOrThrow();
            }
            onError.accept(result.error().map(DataResult.Error::message).orElse("unknown error"));
        } catch (RuntimeException e) {
            onError.accept(e.toString());
        }
        return null;
    }

    /// Reads a map by UUID
    ///
    /// @param readable   Receives the entries that can be read
    /// @param unreadable Receives all other entries, by the key they are saved with
    ///
    /// @return everything that was saved, an error only if the data isn't a map at all
    public static <T, TYPE> DataResult<Map<String, Dynamic<?>>> readMap(DynamicOps<T> ops, T input, Codec<TYPE> codec, Map<UUID, TYPE> readable,
          Map<String, Dynamic<?>> unreadable, Consumer<String> onError) {
        return RAW_MAP.parse(ops, input).map(raw -> {
            raw.forEach((key, value) -> {
                UUID id = null;
                try {
                    id = UUID.fromString(key);
                } catch (IllegalArgumentException e) {
                    onError.accept("Invalid id " + key);
                }
                TYPE entry = id == null ? null : read(codec, value, onError);
                if (entry == null) {
                    unreadable.put(key, value);
                } else {
                    readable.put(id, entry);
                }
            });
            return raw;
        });
    }

    /// Writes a map by UUID together with the entries that could not be read
    public static <T, TYPE> DataResult<T> writeMap(DynamicOps<T> ops, Codec<TYPE> codec, Map<UUID, TYPE> readable, Map<String, Dynamic<?>> unreadable) {
        RecordBuilder<T> builder = ops.mapBuilder();
        readable.forEach((id, entry) -> builder.add(id.toString(), codec.encodeStart(ops, entry)));
        unreadable.forEach((key, value) -> builder.add(key, value.convert(ops).getValue()));
        return builder.build(ops.empty());
    }

    /// Shortens a list of errors to something that fits into a single line of the log
    public static String summary(List<String> errors) {
        String first = errors.isEmpty() ? "" : errors.getFirst();
        return first.length() > 300 ? first.substring(0, 300) + "..." : first;
    }
}
