package mekanism.common.tests.codec;

import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.serialization.Codec;
import java.lang.reflect.Field;
import java.util.List;
import java.util.UUID;
import mekanism.api.security.SecurityMode;
import mekanism.common.Mekanism;
import mekanism.common.component.qio.DriveContents;
import mekanism.common.component.qio.DriveMetadata;
import mekanism.common.content.qio.QIODriveData.QIODriveKey;
import mekanism.common.content.qio.QIOFrequency;
import mekanism.common.content.qio.QIOGlobalItemLookup;
import mekanism.common.inventory.slot.QIODriveSlot;
import mekanism.common.registries.MekanismBlocks;
import mekanism.common.registries.MekanismDataComponents;
import mekanism.common.registries.MekanismItems;
import mekanism.common.tests.helpers.MekGameTestHelper;
import mekanism.common.tile.qio.TileEntityQIODriveArray;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.nbt.TagParser;
import net.minecraft.resources.RegistryOps;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.transfer.item.ItemResource;
import net.neoforged.neoforge.transfer.transaction.Transaction;
import net.neoforged.testframework.annotation.ForEachTest;
import net.neoforged.testframework.annotation.TestHolder;
import net.neoforged.testframework.gametest.EmptyTemplate;
import net.neoforged.testframework.gametest.GameTest;

/// Saved data with an item that can't be read anymore: everything else has to load, and what can't be read has to be saved again the way it was.
@ForEachTest(groups = "codec.unreadable")
public class UnreadableStoredItemsTest {

    private static final String QIO_LOOKUP = "mekanism.common.content.qio.QIOGlobalItemLookup";
    private static final String PERSONAL = "mekanism.common.lib.inventory.personalstorage.PersonalStorageData";
    private static final BlockPos POS = new BlockPos(1, 1, 1);
    private static final UUID GONE = new UUID(1, 1);
    //Everything that can go wrong with a single item
    private static final List<String> BAD_ITEMS = List.of(
          "{id:\"removed_mod:item\"}",
          "{id:\"minecraft:stick\",components:{\"removed_mod:component\":{}}}",
          "{id:\"minecraft:stick\",components:{\"minecraft:enchantments\":{\"removed_mod:enchantment\":1}}}",
          "{id:7}",
          "{}"
    );

    @GameTest
    @EmptyTemplate
    @TestHolder(description = "Tests that item types of the QIO that can't be read don't affect the others and are saved again unchanged.")
    public static void qioTypesKept(final MekGameTestHelper helper) {
        helper.succeedIf(() -> {
            for (String bad : BAD_ITEMS) {
                CompoundTag saved = parse(helper, "{aliases:{},items:{\"" + new UUID(0, 1) + "\":{id:\"minecraft:diamond\"},\"" + GONE + "\":" + bad + ",\"" + new UUID(0, 2) + "\":{id:\"minecraft:emerald\"}}}");
                helper.assertValueEqual(cycle(helper, QIO_LOOKUP, saved), saved, "saved types with " + bad);
            }
        });
    }

    @GameTest
    @EmptyTemplate
    @TestHolder(description = "Tests that slots of a personal storage that can't be read don't affect the others and are saved again unchanged.")
    public static void personalStorageSlotsKept(final MekGameTestHelper helper) {
        helper.succeedIf(() -> {
            String good = "{slot:0,type:{id:\"minecraft:diamond\"},amount:5L}", other = "\"" + new UUID(0, 2) + "\":[{slot:3,type:{id:\"minecraft:emerald\"},amount:6L}]";
            for (String bad : BAD_ITEMS) {
                if (bad.equals("{}")) {//That is how an empty slot is saved
                    continue;
                }
                CompoundTag saved = parse(helper, "{\"" + new UUID(0, 1) + "\":[" + good + ",{slot:1,type:" + bad + ",amount:7L}]," + other + "}");
                helper.assertValueEqual(cycle(helper, PERSONAL, saved), saved, "saved storages with " + bad);
            }
            //A slot that doesn't exist: the item goes to a free one
            CompoundTag saved = parse(helper, "{\"" + new UUID(0, 1) + "\":[" + good + ",{slot:99,type:{id:\"minecraft:stick\"},amount:7L}]," + other + "}");
            CompoundTag expected = parse(helper, "{\"" + new UUID(0, 1) + "\":[" + good + ",{slot:1,type:{id:\"minecraft:stick\"},amount:7L}]," + other + "}");
            helper.assertValueEqual(cycle(helper, PERSONAL, saved), expected, "saved storages with a slot that does not exist");
            //One that isn't a list at all
            saved = parse(helper, "{\"" + new UUID(0, 1) + "\":7," + other + "}");
            helper.assertValueEqual(cycle(helper, PERSONAL, saved), saved, "saved storages with a broken one");
        });
    }

    @GameTest
    @EmptyTemplate("3x3x3")
    @TestHolder(description = "Tests that a QIO drive keeps contents of an unknown type when something else in it changes, and that they take up room.")
    public static void driveKeepsUnknownContents(final MekGameTestHelper helper) {
        helper.succeedIf(() -> {
            helper.setBlock(POS, MekanismBlocks.QIO_DRIVE_ARRAY.defaultState());
            TileEntityQIODriveArray array = helper.getBlockEntity(POS, TileEntityQIODriveArray.class);
            RegistryOps<Tag> ops = helper.getLevel().registryAccess().createSerializationContext(NbtOps.INSTANCE);
            ItemResource diamond = ItemResource.of(Items.DIAMOND), dirt = ItemResource.of(Items.DIRT);
            UUID diamondId = QIOGlobalItemLookup.instance().getOrTrackUUID(diamond);
            //5 diamonds and 7 of something that is not in the list of types
            DriveContents contents = DriveContents.CODEC.parse(NbtOps.INSTANCE, new net.minecraft.nbt.LongArrayTag(new long[]{
                  diamondId.getMostSignificantBits(), diamondId.getLeastSignificantBits(), 5, GONE.getMostSignificantBits(), GONE.getLeastSignificantBits(), 7
            })).getOrThrow(helper::assertionException);
            ItemResource empty = MekanismItems.BASE_QIO_DRIVE.asResource();
            DriveMetadata metadata = empty.get(MekanismDataComponents.DRIVE_METADATA);
            ItemResource drive = empty.with(MekanismDataComponents.DRIVE_CONTENTS, contents)
                  .with(MekanismDataComponents.DRIVE_METADATA, new DriveMetadata(12, 2, metadata.capacity()));
            QIODriveSlot slot = array.getDriveSlots().getFirst();
            slot.setContents(drive, 1, null);

            QIOFrequency frequency = new QIOFrequency("unknown_contents", Mekanism.gameProfile.id(), SecurityMode.PUBLIC);
            frequency.setRegistries(helper.getLevel().registryAccess());
            QIODriveKey key = new QIODriveKey(array, 0);
            frequency.addDrive(key, slot.resource());
            helper.assertValueEqual(frequency.getStored(diamond), 5L, "diamonds that can be used");
            helper.assertValueEqual(frequency.getTotalItemCount(), 5L, "items that can be used");
            helper.assertValueEqual(frequency.getTotalItemCountCapacity(), metadata.capacity().count() - 7, "room for items");
            helper.assertValueEqual(frequency.getTotalItemTypeCapacity(), metadata.capacity().types() - 1, "room for types");

            //Any change writes the contents of the drive again, up to taking out everything that can be taken out
            try (Transaction transaction = Transaction.openRoot()) {
                helper.assertValueEqual(frequency.massInsert(dirt, 3, transaction), 3L, "inserted dirt");
                transaction.commit();
            }
            assertDrive(helper, slot, 15, 3);
            try (Transaction transaction = Transaction.openRoot()) {
                helper.assertValueEqual(frequency.massExtract(dirt, 3, transaction), 3L, "extracted dirt");
                helper.assertValueEqual(frequency.massExtract(diamond, 5, transaction), 5L, "extracted diamonds");
                transaction.commit();
            }
            assertDrive(helper, slot, 7, 1);
            //Full to the last item, and nothing is left behind by an attempt to add more
            long room = metadata.capacity().count() - 7;
            try (Transaction transaction = Transaction.openRoot()) {
                helper.assertValueEqual(frequency.massInsert(dirt, Long.MAX_VALUE, transaction), room, "inserted until full");
                helper.assertValueEqual(frequency.massInsert(diamond, 1, transaction), 0L, "inserted into a full drive");
                transaction.commit();
            }
            assertDrive(helper, slot, metadata.capacity().count(), 2);
            frequency.removeDrive(key, true, true);
            assertDrive(helper, slot, metadata.capacity().count(), 2);
            helper.assertValueEqual(frequency.getTotalItemCount(), 0L, "items left after removing the drive");
            helper.assertValueEqual(frequency.getTotalItemCountCapacity(), 0L, "room left after removing the drive");
            helper.assertValueEqual(frequency.getTotalItemTypeCapacity(), 0, "room for types left after removing the drive");
            //and the drive can be written
            DriveContents.CODEC.encodeStart(ops, slot.resource().get(MekanismDataComponents.DRIVE_CONTENTS)).getOrThrow(helper::assertionException);
            slot.setContents(ItemResource.EMPTY, 0, null);
        });
    }

    private static void assertDrive(MekGameTestHelper helper, QIODriveSlot slot, long count, int types) {
        DriveContents contents = slot.resource().get(MekanismDataComponents.DRIVE_CONTENTS);
        helper.assertValueEqual(contents.namedItemMap().getLong(GONE), 7L, "amount of the unknown type in the drive");
        helper.assertValueEqual(contents.namedItemMap().size(), types, "types in the drive");
        DriveMetadata metadata = slot.resource().get(MekanismDataComponents.DRIVE_METADATA);
        helper.assertValueEqual(metadata.count(), count, "count the drive shows");
        helper.assertValueEqual(metadata.types(), types, "types the drive shows");
    }

    private static CompoundTag parse(MekGameTestHelper helper, String snbt) {
        try {
            return TagParser.parseCompoundFully(snbt);
        } catch (CommandSyntaxException e) {
            throw helper.assertionException(e.getMessage());
        }
    }

    /// Loads and saves it the way a server does
    @SuppressWarnings("unchecked")
    private static Tag cycle(MekGameTestHelper helper, String type, CompoundTag saved) {
        RegistryOps<Tag> ops = helper.getLevel().registryAccess().createSerializationContext(NbtOps.INSTANCE);
        try {
            Field field = Class.forName(type).getDeclaredField("CODEC");
            field.setAccessible(true);
            Codec<Object> codec = (Codec<Object>) field.get(null);
            return codec.encodeStart(ops, codec.parse(ops, saved.copy()).getOrThrow(helper::assertionException)).getOrThrow(helper::assertionException);
        } catch (ReflectiveOperationException e) {
            throw helper.assertionException(e.toString());
        } catch (IndexOutOfBoundsException e) {
            throw helper.assertionException("Loading failed, everything is lost: " + e);
        }
    }
}
