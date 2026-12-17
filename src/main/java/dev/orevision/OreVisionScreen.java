package dev.orevision;

import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** Einstellungs-Menü: an/aus, Radius, welche Erze, HUD. Öffnen mit /ores oder Taste O. */
public class OreVisionScreen extends Screen {
	private Button activeButton;
	private Button radiusButton;
	private Button hudButton;

	public OreVisionScreen() {
		super(Component.literal("Ore Vision"));
	}

	@Override
	protected void init() {
		int cx = this.width / 2;
		int y = 36;

		// --- An / Aus
		activeButton = addRenderableWidget(Button.builder(activeText(), b -> {
			OreVisionClient.setActive(!OreVisionClient.isActive());
			b.setMessage(activeText());
		}).bounds(cx - 102, y, 204, 20).build());

		y += 26;

		// --- Radius:  «  -  [Radius: 32]  +  »
		addRenderableWidget(Button.builder(Component.literal("«"), b -> changeRadius(-32)).bounds(cx - 102, y, 20, 20).build());
		addRenderableWidget(Button.builder(Component.literal("-"), b -> changeRadius(-8)).bounds(cx - 80, y, 20, 20).build());
		radiusButton = addRenderableWidget(Button.builder(radiusText(), b -> { }).bounds(cx - 58, y, 116, 20).build());
		radiusButton.active = false;
		addRenderableWidget(Button.builder(Component.literal("+"), b -> changeRadius(8)).bounds(cx + 60, y, 20, 20).build());
		addRenderableWidget(Button.builder(Component.literal("»"), b -> changeRadius(32)).bounds(cx + 82, y, 20, 20).build());

		y += 32;

		// --- Erze (2 Spalten)
		OreType[] types = OreType.values();

		for (int i = 0; i < types.length; i++) {
			OreType type = types[i];
			int col = i % 2;
			int row = i / 2;
			int bx = cx - 102 + col * 106;
			int by = y + row * 22;

			addRenderableWidget(Button.builder(oreText(type), b -> {
				OreVisionClient.toggleOre(type);
				b.setMessage(oreText(type));
			}).bounds(bx, by, 98, 20).build());
		}

		y += ((types.length + 1) / 2) * 22 + 10;

		// --- HUD
		hudButton = addRenderableWidget(Button.builder(hudText(), b -> {
			OreVisionClient.setHud(!OreVisionClient.isHud());
			b.setMessage(hudText());
		}).bounds(cx - 102, y, 204, 20).build());

		y += 26;

		addRenderableWidget(Button.builder(Component.literal("Fertig"), b -> onClose()).bounds(cx - 102, y, 204, 20).build());
	}

	private void changeRadius(int delta) {
		OreVisionClient.setRadius(OreVisionClient.getRadius() + delta);
		radiusButton.setMessage(radiusText());
	}

	private static Component activeText() {
		return Component.literal("Ore Vision: ").append(OreVisionClient.isActive()
				? Component.literal("AN").withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD)
				: Component.literal("AUS").withStyle(ChatFormatting.RED, ChatFormatting.BOLD));
	}

	private static Component radiusText() {
		return Component.literal("Radius: " + OreVisionClient.getRadius() + " Blöcke");
	}

	private static Component hudText() {
		return Component.literal("Anzeige am Bildschirm: ").append(OreVisionClient.isHud()
				? Component.literal("AN").withStyle(ChatFormatting.GREEN)
				: Component.literal("AUS").withStyle(ChatFormatting.RED));
	}

	private static Component oreText(OreType type) {
		return Component.literal(type.enabled ? "✔ " : "✘ ")
				.withStyle(type.enabled ? ChatFormatting.GREEN : ChatFormatting.DARK_GRAY)
				.append(Component.literal(type.displayName).withStyle(type.enabled ? type.chatColor : ChatFormatting.GRAY));
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
		super.extractRenderState(graphics, mouseX, mouseY, delta);
		graphics.centeredText(Minecraft.getInstance().font, "Ore Vision", this.width / 2, 16, 0xFF55FFFF);
		graphics.centeredText(Minecraft.getInstance().font, "Hinweis: Weiter als deine Sichtweite (Chunks) kann nicht gesucht werden.",
				this.width / 2, this.height - 14, 0xFF888888);
	}

	@Override
	public boolean isPauseScreen() {
		return false;
	}
}
