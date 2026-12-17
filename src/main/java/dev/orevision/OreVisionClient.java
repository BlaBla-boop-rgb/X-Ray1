package dev.orevision;

import java.util.List;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;

import net.minecraft.ChatFormatting;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.core.BlockPos;
import net.minecraft.gizmos.GizmoStyle;
import net.minecraft.gizmos.Gizmos;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.Identifier;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;

public class OreVisionClient implements ClientModInitializer {
	public static final int MIN_RADIUS = 8;
	public static final int MAX_RADIUS = 128;
	/** Höchstens so viele Rahmen (die nächsten zuerst), damit es nicht ruckelt. */
	private static final int MAX_BOXES = 5000;
	/** Pause zwischen zwei Suchdurchläufen in Ticks. */
	private static final int RESCAN_DELAY = 10;
	/** Wie genau man auf ein Erz zielen muss, damit der Name erscheint (~3°). */
	private static final double AIM_COS = Math.cos(Math.toRadians(3.0));

	private static boolean active = false;
	private static boolean hud = true;
	private static int radius = 32;

	private static final OreScanner SCANNER = new OreScanner();
	private static int waitTicks = 0;
	private static boolean openScreenNextTick = false;
	private static KeyMapping openKey;

	private static volatile List<OreScanner.Found> found = List.of();

	@Override
	public void onInitializeClient() {
		KeyMapping.Category category = KeyMapping.Category.register(Identifier.fromNamespaceAndPath("orevision", "main"));
		openKey = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.orevision.open", InputConstants.KEY_O, category));

		ClientCommandRegistrationCallback.EVENT.register((dispatcher, buildContext) -> registerCommands(dispatcher));
		ClientTickEvents.END_CLIENT_TICK.register(OreVisionClient::onTick);
		LevelRenderEvents.BEFORE_GIZMOS.register(OreVisionClient::onRender);
		HudElementRegistry.attachElementBefore(VanillaHudElements.CHAT,
				Identifier.fromNamespaceAndPath("orevision", "hud"), OreVisionClient::onHud);
	}

	// ---------------------------------------------------------------- Einstellungen

	public static boolean isActive() {
		return active;
	}

	public static void setActive(boolean value) {
		active = value;
		SCANNER.cancel();
		waitTicks = 0;

		if (!active) {
			found = List.of();
		}
	}

	public static boolean isHud() {
		return hud;
	}

	public static void setHud(boolean value) {
		hud = value;
	}

	public static int getRadius() {
		return radius;
	}

	public static void setRadius(int value) {
		radius = Math.max(MIN_RADIUS, Math.min(MAX_RADIUS, value));
		SCANNER.cancel();
		waitTicks = 0;
	}

	public static void toggleOre(OreType type) {
		type.enabled = !type.enabled;
		SCANNER.cancel();
		waitTicks = 0;
	}

	// ---------------------------------------------------------------- Tick / Suche

	private static void onTick(Minecraft mc) {
		while (openKey.consumeClick()) {
			if (mc.screen == null) {
				openScreenNextTick = true;
			}
		}

		if (openScreenNextTick) {
			openScreenNextTick = false;
			mc.setScreen(new OreVisionScreen());
		}

		if (!active || mc.level == null || mc.player == null) {
			return;
		}

		if (!SCANNER.isRunning()) {
			if (waitTicks > 0) {
				waitTicks--;
				return;
			}

			SCANNER.start(mc.level, mc.player.blockPosition(), radius);
		}

		List<OreScanner.Found> result = SCANNER.step(mc.level, MAX_BOXES);

		if (result != null) {
			found = result;
			waitTicks = RESCAN_DELAY;
		}
	}

	// ---------------------------------------------------------------- Rahmen in der Welt

	private static void onRender(LevelRenderContext context) {
		Minecraft mc = Minecraft.getInstance();

		if (!active || mc.level == null) {
			return;
		}

		List<OreScanner.Found> list = found;

		if (list.isEmpty()) {
			return;
		}

		Vec3 cam = context.levelState().cameraRenderState.pos;
		double maxSq = (radius + 2.0) * (radius + 2.0);

		for (OreScanner.Found f : list) {
			if (!f.type().enabled) {
				continue;
			}

			BlockPos p = f.pos();
			double dx = p.getX() + 0.5 - cam.x;
			double dy = p.getY() + 0.5 - cam.y;
			double dz = p.getZ() + 0.5 - cam.z;

			if (dx * dx + dy * dy + dz * dz > maxSq) {
				continue;
			}

			// Schon abgebaut? Dann keinen Rahmen mehr zeigen.
			if (!f.type().test(mc.level.getBlockState(p))) {
				continue;
			}

			AABB box = new AABB(p).inflate(0.002);
			Gizmos.cuboid(box, GizmoStyle.stroke(f.type().color, 2.0f)).setAlwaysOnTop();
		}
	}

	// ---------------------------------------------------------------- Anzeige am Bildschirm

	private static void onHud(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
		Minecraft mc = Minecraft.getInstance();

		if (!active || !hud || mc.player == null || mc.level == null || mc.options.hideGui) {
			return;
		}

		Font font = mc.font;
		List<OreScanner.Found> list = found;
		OreType[] types = OreType.values();
		int[] counts = new int[types.length];
		double[] nearest = new double[types.length];
		java.util.Arrays.fill(nearest, Double.MAX_VALUE);

		Vec3 eye = mc.player.getEyePosition();
		Vec3 look = mc.player.getViewVector(1.0f);
		OreScanner.Found aimed = null;
		double aimedDot = AIM_COS;
		double aimedDist = 0;

		for (OreScanner.Found f : list) {
			if (!f.type().enabled) {
				continue;
			}

			double dx = f.pos().getX() + 0.5 - eye.x;
			double dy = f.pos().getY() + 0.5 - eye.y;
			double dz = f.pos().getZ() + 0.5 - eye.z;
			double dist = Math.sqrt(dx * dx + dy * dy + dz * dz);

			if (dist > radius + 2) {
				continue;
			}

			int i = f.type().ordinal();
			counts[i]++;
			nearest[i] = Math.min(nearest[i], dist);

			if (dist > 0.5) {
				double dot = (dx * look.x + dy * look.y + dz * look.z) / dist;

				// genauer drauf gezielt – oder gleich genau, aber näher
				if (dot > aimedDot || (aimed != null && Math.abs(dot - aimedDot) < 1e-4 && dist < aimedDist)) {
					aimed = f;
					aimedDot = dot;
					aimedDist = dist;
				}
			}
		}

		// --- Liste oben links
		int x = 4;
		int y = 4;
		int lines = 1;

		for (int c : counts) {
			if (c > 0) {
				lines++;
			}
		}

		if (lines == 1) {
			lines++;
		}

		graphics.fill(x - 2, y - 2, x + 150, y + lines * 11, 0x90000000);
		graphics.text(font, "Ore Vision  (Radius " + radius + ")", x, y, 0xFF55FFFF);
		y += 11;

		boolean any = false;

		for (OreType type : types) {
			int c = counts[type.ordinal()];

			if (c == 0) {
				continue;
			}

			any = true;
			graphics.fill(x, y + 1, x + 7, y + 8, type.color);
			graphics.text(font, type.displayName + ": " + c, x + 11, y, 0xFFFFFFFF);
			String d = (int) Math.round(nearest[type.ordinal()]) + "m";
			graphics.text(font, d, x + 146 - font.width(d), y, 0xFFAAAAAA);
			y += 11;
		}

		if (!any) {
			graphics.text(font, SCANNER.isRunning() ? "Suche läuft…" : "Keine Erze in der Nähe", x, y, 0xFFAAAAAA);
		}

		// --- Name des anvisierten Erzes unter dem Fadenkreuz
		if (aimed != null) {
			String label = aimed.type().displayName + "  –  " + (int) Math.round(aimedDist) + " Blöcke";
			int cx = graphics.guiWidth() / 2;
			int cy = graphics.guiHeight() / 2 + 12;
			int w = font.width(label);
			graphics.fill(cx - w / 2 - 4, cy - 2, cx + w / 2 + 4, cy + 10, 0xA0000000);
			graphics.centeredText(font, label, cx, cy, aimed.type().color);
		}
	}

	// ---------------------------------------------------------------- Befehle

	private static void registerCommands(CommandDispatcher<FabricClientCommandSource> dispatcher) {
		LiteralArgumentBuilder<FabricClientCommandSource> root = ClientCommands.literal("ores")
				.executes(ctx -> {
					openScreenNextTick = true; // Chat schließt sich erst, dann öffnet das Menü
					return 1;
				})
				.then(ClientCommands.literal("on").executes(ctx -> feedbackActive(ctx.getSource(), true)))
				.then(ClientCommands.literal("off").executes(ctx -> feedbackActive(ctx.getSource(), false)))
				.then(ClientCommands.literal("radius")
						.then(ClientCommands.argument("blocks", IntegerArgumentType.integer(MIN_RADIUS, MAX_RADIUS))
								.executes(ctx -> {
									setRadius(IntegerArgumentType.getInteger(ctx, "blocks"));
									ctx.getSource().sendFeedback(prefix().append(Component.literal("Radius auf " + radius + " Blöcke gesetzt.").withStyle(ChatFormatting.WHITE)));
									return 1;
								})));

		LiteralArgumentBuilder<FabricClientCommandSource> toggle = ClientCommands.literal("toggle");

		for (OreType type : OreType.values()) {
			toggle.then(ClientCommands.literal(type.id).executes(ctx -> {
				toggleOre(type);
				ctx.getSource().sendFeedback(prefix()
						.append(Component.literal(type.displayName).withStyle(type.chatColor))
						.append(Component.literal(type.enabled ? " wird angezeigt." : " wird ausgeblendet.").withStyle(ChatFormatting.WHITE)));
				return 1;
			}));
		}

		root.then(toggle);
		dispatcher.register(root);
	}

	private static int feedbackActive(FabricClientCommandSource source, boolean value) {
		setActive(value);
		source.sendFeedback(prefix().append(active
				? Component.literal("AN").withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD)
				: Component.literal("AUS").withStyle(ChatFormatting.RED, ChatFormatting.BOLD)));
		return 1;
	}

	private static MutableComponent prefix() {
		return Component.literal("[Ore Vision] ").withStyle(ChatFormatting.DARK_AQUA);
	}
}
