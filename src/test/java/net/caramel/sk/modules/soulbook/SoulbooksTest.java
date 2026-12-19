package net.caramel.sk.modules.soulbook;

import net.caramel.sk.MinecraftBootstrap;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.network.Filterable;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.WrittenBookContent;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SoulbooksTest {
	private static final UUID SIGNER = UUID.fromString("11111111-2222-3333-4444-555555555555");

	@BeforeAll
	static void bootstrap() {
		MinecraftBootstrap.run();
	}

	private static ItemStack signed(String title) {
		ItemStack book = new ItemStack(Items.WRITTEN_BOOK);
		book.set(DataComponents.WRITTEN_BOOK_CONTENT, new WrittenBookContent(Filterable.passThrough(title), "Signer", 0, List.of(), true));
		return book;
	}

	private static ItemStack named(ItemStack stack, String name) {
		stack.set(DataComponents.CUSTOM_NAME, Component.literal(name));
		return stack;
	}

	@Test
	void titleBindsInAnyCase() {
		for (String title : List.of("soulbook", "Soulbook", "SOULBOOK", " sOuLbOoK ")) assertTrue(Soulbooks.isBound(signed(title)), title);
		for (String title : List.of("diary", "soul book", "my soulbook", "")) assertFalse(Soulbooks.isBound(signed(title)), title);
	}

	@Test
	void anvilNameDecidesOverTheTitle() {
		assertTrue(Soulbooks.isBound(named(signed("diary"), "SoulBook")));
		assertFalse(Soulbooks.isBound(named(signed("soulbook"), "diary")));
	}

	@Test
	void onlySignedBooksAreSoulbooks() {
		assertFalse(Soulbooks.isBound(named(new ItemStack(Items.WRITABLE_BOOK), "soulbook")));
		assertFalse(Soulbooks.isBound(named(new ItemStack(Items.BOOK), "soulbook")));
	}

	@Test
	void signingRecordsTheSignerOnSoulbooksOnly() {
		assertEquals(Optional.of(SIGNER), Soulbooks.recordedOwner(Soulbooks.bind(signed("Soulbook"), SIGNER)));
		ItemStack diary = Soulbooks.bind(signed("diary"), SIGNER);
		assertEquals(Optional.empty(), Soulbooks.recordedOwner(diary));
		assertTrue(ItemStack.isSameItemSameComponents(signed("diary"), diary));
	}
}
