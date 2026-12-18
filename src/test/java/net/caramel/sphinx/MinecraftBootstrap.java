package net.caramel.sphinx;

import net.minecraft.SharedConstants;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.data.registries.VanillaRegistries;
import net.minecraft.server.Bootstrap;

/** Loads vanilla registries and item components once, so tests can build real item stacks. */
public final class MinecraftBootstrap {
	private static boolean done;

	private MinecraftBootstrap() {
	}

	public static synchronized void run() {
		if (done) return;
		SharedConstants.tryDetectVersion();
		Bootstrap.bootStrap();
		BuiltInRegistries.DATA_COMPONENT_INITIALIZERS.build(VanillaRegistries.createWorldLookup()).forEach(pending -> pending.apply());
		done = true;
	}
}
