package mekanism.common.tests.recipe;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import mekanism.api.recipes.ItemStackToItemStackRecipe;
import mekanism.api.recipes.basic.BasicItemStackToItemStackRecipe;
import mekanism.api.recipes.book.CrushingBookCategory;
import mekanism.api.recipes.book.CrushingBookCategory.CrushingBookInfo;
import mekanism.api.recipes.book.EnrichingBookCategory;
import mekanism.api.recipes.book.EnrichingBookCategory.EnrichingBookInfo;
import mekanism.common.recipe.MekanismRecipeType;
import mekanism.common.tests.helpers.RecipeTestHelper;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.neoforged.testframework.DynamicTest;
import net.neoforged.testframework.annotation.ForEachTest;
import net.neoforged.testframework.annotation.TestHolder;
import net.neoforged.testframework.gametest.EmptyTemplate;
import net.neoforged.testframework.gametest.GameTest;

@ForEachTest(groups = "recipe.resin")
public class ResinDuplicationTest {

    /// Resin clumps an item is made of. Clumps smelt into bricks and a block crafts back into clumps, so a machine that gives more of them than it takes
    /// creates resin from nothing.
    private static final Map<Item, Integer> CLUMPS = Map.of(
          Items.RESIN_CLUMP, 1,
          Items.RESIN_BRICK, 1,
          Items.RESIN_BLOCK, 9,
          Items.RESIN_BRICKS, 4,
          Items.CHISELED_RESIN_BRICKS, 4
    );

    @GameTest
    @EmptyTemplate
    @TestHolder(description = "Tests that crushing or enriching resin never gives more resin than it takes.")
    public static void testResinRecipes(final DynamicTest test) {
        test.onGameTest(RecipeTestHelper.class, helper -> helper.succeedIf(() -> {
            List<String> gains = new ArrayList<>();
            List<RecipeHolder<ItemStackToItemStackRecipe<CrushingBookCategory, CrushingBookInfo>>> crushing = helper.getRecipes(MekanismRecipeType.CRUSHING);
            List<RecipeHolder<ItemStackToItemStackRecipe<EnrichingBookCategory, EnrichingBookInfo>>> enriching = helper.getRecipes(MekanismRecipeType.ENRICHING);
            int checked = check(crushing, gains) + check(enriching, gains);
            if (checked == 0) {
                helper.fail("No resin recipes found");
            } else if (!gains.isEmpty()) {
                helper.fail(gains.size() + " recipes create resin: " + String.join("; ", gains));
            }
        }));
    }

    private static int check(List<? extends RecipeHolder<? extends ItemStackToItemStackRecipe<?, ?>>> recipes, List<String> gains) {
        int checked = 0;
        for (RecipeHolder<? extends ItemStackToItemStackRecipe<?, ?>> holder : recipes) {
            if (!(holder.value() instanceof BasicItemStackToItemStackRecipe<?, ?> recipe)) {
                continue;
            }
            ItemStack output = recipe.getOutputRaw().create();
            Integer clumpsOut = CLUMPS.get(output.getItem());
            if (clumpsOut == null) {
                continue;
            }
            for (Map.Entry<Item, Integer> entry : CLUMPS.entrySet()) {
                ItemStack probe = new ItemStack(entry.getKey(), entry.getKey().getDefaultMaxStackSize());
                if (recipe.getInput().test(probe)) {
                    checked++;
                    long in = entry.getValue() * (long) recipe.getInput().getNeededAmount(probe);
                    long out = clumpsOut * (long) output.getCount();
                    if (out > in) {
                        gains.add(holder.id() + " turns " + in + " resin into " + out);
                    }
                }
            }
        }
        return checked;
    }
}
