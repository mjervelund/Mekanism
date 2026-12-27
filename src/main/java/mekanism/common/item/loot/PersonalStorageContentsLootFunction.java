package mekanism.common.item.loot;

import com.mojang.serialization.MapCodec;
import java.util.Set;
import mekanism.common.tile.TileEntityPersonalStorage;
import net.minecraft.util.context.ContextKey;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.storage.loot.LootContext;
import net.minecraft.world.level.storage.loot.functions.LootItemFunction;
import net.minecraft.world.level.storage.loot.parameters.LootContextParams;

/// Loot function which adds the inv id to the stack, that the Personal Storage inventory is copied to in the saved data when the block is removed
public class PersonalStorageContentsLootFunction implements LootItemFunction {

    public static final PersonalStorageContentsLootFunction INSTANCE = new PersonalStorageContentsLootFunction();
    public static final MapCodec<PersonalStorageContentsLootFunction> MAP_CODEC = MapCodec.unit(INSTANCE);

    private PersonalStorageContentsLootFunction() {
    }

    public static LootItemFunction.Builder builder() {
        return () -> INSTANCE;
    }

    @Override
    public MapCodec<? extends LootItemFunction> codec() {
        return MAP_CODEC;
    }

    @Override
    public ItemStack apply(ItemStack stack, LootContext lootContext) {
        BlockEntity blockEntity = lootContext.getOptional(LootContextParams.BLOCK_ENTITY);
        //Note: The stored inventories are saved per owner, a block without an owner drops its contents when it is removed instead
        if (blockEntity instanceof TileEntityPersonalStorage personalStorage && personalStorage.getOwnerUUID() != null) {
            //Note: This is also asked by things that don't break the block (or only do so if they have room for the drops), so the tile only stores its contents
            // once it is really gone
            personalStorage.attachStoredContents(stack);
        }
        return stack;
    }

    @Override
    public Set<ContextKey<?>> getReferencedContextParams() {
        return MekanismLootFunctions.BLOCK_ENTITY_LOOT_CONTEXT;
    }
}