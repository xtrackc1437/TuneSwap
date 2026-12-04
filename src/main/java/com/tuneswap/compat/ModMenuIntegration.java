package com.tuneswap.compat;

import com.terraformersmc.modmenu.api.ConfigScreenFactory;
import com.terraformersmc.modmenu.api.ModMenuApi;
import com.tuneswap.ui.TuneSwapScreen;

/**
 * Optional ModMenu integration: this is what makes the "config" button appear on the mod list entry.
 * <p>
 * ModMenu is a compile-only dependency and is never bundled. Fabric only loads the {@code modmenu}
 * entrypoint when the ModMenu mod is present, so nothing here is touched otherwise.
 */
public final class ModMenuIntegration implements ModMenuApi {
	@Override
	public ConfigScreenFactory<?> getModConfigScreenFactory() {
		// Returning the main screen (rather than a settings page) is deliberate: TuneSwap has no
		// separate config UI, the list screen *is* the settings surface.
		return TuneSwapScreen::new;
	}
}
