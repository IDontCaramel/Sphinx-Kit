package net.caramel.sk.testkit;

import net.caramel.sk.modules.towns.Town;
import net.caramel.sk.modules.towns.TownStorage;
import net.caramel.sk.testkit.SkTestKit.Checks;
import net.caramel.sk.testkit.SkTestKit.TestPlayer;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.permissions.LevelBasedPermissionSet;

import java.util.Optional;
import java.util.Set;

/** Town checks through the real commands. {@code /town invite} needs Buyer and Pat to be connected, which the smoke script does. */
final class TownScenarios {
	private final MinecraftServer server;
	private final Checks checks;
	private final TestPlayer owner;
	private final TestPlayer buyer;
	private final TestPlayer pat;
	private final TestPlayer miner;

	private TownScenarios(MinecraftServer server, ServerLevel level, BlockPos spawn, Checks checks) {
		this.server = server;
		this.checks = checks;
		this.owner = TestPlayer.create(level, "Owner", spawn);
		this.buyer = TestPlayer.create(level, "Buyer", spawn);
		this.pat = TestPlayer.create(level, "Pat", spawn);
		this.miner = TestPlayer.create(level, "Miner", spawn);
	}

	static boolean run(String scenario, MinecraftServer server, ServerLevel level, BlockPos spawn, Checks checks) {
		TownScenarios scenarios = new TownScenarios(server, level, spawn, checks);
		switch (scenario) {
			case "towns-play" -> scenarios.play(TestPlayer.create(level, "Admin", spawn), TestPlayer.create(level, "Placer", spawn));
			case "towns-restart" -> scenarios.afterRestart();
			default -> {
				return false;
			}
		}
		return true;
	}

	/** Leaves Alpha established with Owner and Buyer, and Beta and Delta still forming. */
	private void play(TestPlayer admin, TestPlayer placer) {
		CommandSourceStack operator = admin.createCommandSourceStack().withPermission(LevelBasedPermissionSet.GAMEMASTER);
		run(owner, "town create Alpha Owner");
		checks.check("ordinary players cannot create towns", town("Alpha").isEmpty(), state("Alpha", owner));
		server.getCommands().performPrefixedCommand(operator, "town create Alpha Owner");
		checks.check("an admin assigns another player as leader", members("Alpha").equals(Set.of("Owner")) && forming("Alpha"), state("Alpha", admin));
		server.getCommands().performPrefixedCommand(operator, "town create " + "x".repeat(33) + " Miner");
		checks.check("a name over 32 characters is refused", town("x".repeat(33)).isEmpty(), admin.messages.toString());

		run(buyer, "town accept Alpha");
		checks.check("nobody joins without an invitation", members("Alpha").equals(Set.of("Owner")), state("Alpha", buyer));
		run(owner, "town invite Buyer");
		checks.check("an invited player is not in the town yet", members("Alpha").equals(Set.of("Owner")), state("Alpha", owner));
		run(miner, "town accept Alpha");
		checks.check("someone else cannot accept the invitation", members("Alpha").equals(Set.of("Owner")), state("Alpha", miner));
		run(owner, "town invite Buyer");
		checks.check("a second invitation waits for the first", owner.messages.contains("Buyer already has an open invitation to Alpha."), owner.messages.toString());
		run(buyer, "town accept Alpha");
		checks.check("the invited player joins by accepting", members("Alpha").equals(Set.of("Owner", "Buyer")) && forming("Alpha"), state("Alpha", owner));
		run(buyer, "town invite Pat");
		run(pat, "town accept Alpha");
		checks.check("a member who is not the owner cannot invite", members("Alpha").equals(Set.of("Owner", "Buyer")), state("Alpha", buyer));
		run(owner, "town invite Pat");
		run(pat, "town accept Alpha");
		checks.check("the third player establishes the town", members("Alpha").equals(Set.of("Owner", "Buyer", "Pat")) && !forming("Alpha"), state("Alpha", owner));
		run(buyer, "town remove Pat");
		checks.check("a member who is not the owner cannot remove", members("Alpha").contains("Pat"), state("Alpha", buyer));
		run(owner, "town remove Owner");
		checks.check("the owner is sent to /town disband", members("Alpha").contains("Owner")
				&& owner.messages.contains("You cannot remove yourself. Use /town disband to disband the town."), owner.messages.toString());
		run(owner, "town leave");
		checks.check("the owner cannot leave", members("Alpha").contains("Owner"), state("Alpha", owner));
		run(pat, "town leave");
		checks.check("a member leaves and the hour stays over", members("Alpha").equals(Set.of("Owner", "Buyer")) && !forming("Alpha"), state("Alpha", pat));
		run(pat, "town accept Alpha");
		checks.check("an invitation works once", !members("Alpha").contains("Pat"), state("Alpha", pat));
		run(owner, "town invite Pat");
		run(pat, "town accept alpha");
		checks.check("a player who left can be invited back", members("Alpha").contains("Pat"), state("Alpha", pat));
		run(owner, "town remove pat");
		checks.check("the owner removes a member and the hour stays over", members("Alpha").equals(Set.of("Owner", "Buyer")) && !forming("Alpha"), state("Alpha", owner));

		run(buyer, "town disband Alpha");
		run(buyer, "town disband");
		run(buyer, "town confirm");
		checks.check("a member cannot disband the town", town("Alpha").isPresent(), state("Alpha", buyer));

		server.getCommands().performPrefixedCommand(operator, "town create Gamma Pat");
		server.getCommands().performPrefixedCommand(operator, "town disband gamma");
		checks.check("an operator's disband waits for confirmation", town("Gamma").isPresent()
				&& admin.messages.contains("Run /town confirm within 30 seconds to disband Gamma."), state("Gamma", admin));
		server.getCommands().performPrefixedCommand(operator, "town confirm");
		checks.check("an operator disbands a town by name", town("Gamma").isEmpty() && town("Alpha").isPresent(), state("Gamma", admin));

		server.getCommands().performPrefixedCommand(operator, "town create Beta Miner");
		server.getCommands().performPrefixedCommand(operator, "town create Delta Placer");
		checks.check("two more towns are forming", forming("Beta") && forming("Delta"), state("Beta", miner) + state("Delta", placer));
	}

	private void afterRestart() {
		run(miner, "town stats");
		checks.check("history includes manual and automatic disbands", miner.messages.contains("Gamma (disbanded) — Leader: Pat")
				&& miner.messages.contains("Beta (disbanded) — Leader: Miner"), miner.messages.toString());
		run(miner, "town stats alpha");
		checks.check("stats remember former members", miner.messages.stream().anyMatch(message ->
				message.contains("Leader: Owner") && message.contains("Current members:") && message.contains("Previous members: Pat")), miner.messages.toString());
		run(miner, "town stats GAMMA");
		checks.check("stats remember the final roster", miner.messages.stream().anyMatch(message ->
				message.contains("Gamma (disbanded)") && message.contains("Members at disbandment: Pat")), miner.messages.toString());
		checks.check("an established town survives a restart", members("Alpha").equals(Set.of("Owner", "Buyer")) && !forming("Alpha"), state("Alpha", owner));
		checks.check("Buyer is offline", server.getPlayerList().getPlayerByName("Buyer") == null, "still online");
		run(owner, "town remove Buyer");
		checks.check("the owner removes an offline member", members("Alpha").equals(Set.of("Owner")), state("Alpha", owner));

		run(owner, "town disband");
		run(buyer, "town confirm");
		checks.check("the owner's disband waits for their own confirmation", town("Alpha").isPresent(), state("Alpha", owner));
		run(owner, "town confirm");
		checks.check("the owner disbands the town", town("Alpha").isEmpty(), state("Alpha", owner));
		server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "town create Alpha Owner");
		run(owner, "town confirm");
		checks.check("a confirmation works once", town("Alpha").isPresent(), state("Alpha", owner));
		run(owner, "town disband");
		run(owner, "town confirm");
	}

	private void run(TestPlayer player, String command) {
		server.getCommands().performPrefixedCommand(player.createCommandSourceStack(), command);
	}

	private Optional<Town> town(String name) {
		return TownStorage.find(server).flatMap(storage -> storage.byName(name));
	}

	private Set<String> members(String name) {
		return town(name).map(town -> Set.copyOf(town.members().values())).orElse(Set.of());
	}

	private boolean forming(String name) {
		return town(name).flatMap(Town::deadline).isPresent();
	}

	private String state(String name, TestPlayer player) {
		return name + " members " + members(name) + ", forming " + forming(name) + ", " + player.messages;
	}
}
