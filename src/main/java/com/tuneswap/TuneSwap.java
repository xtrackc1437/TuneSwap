package com.tuneswap;

import net.minecraft.resources.Identifier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Shared constants and helpers.
 */
public final class TuneSwap {
	public static final String MOD_ID = "tuneswap";
	public static final Logger LOG = LoggerFactory.getLogger("TuneSwap");

	private TuneSwap() {
	}

	public static Identifier id(String path) {
		return Identifier.fromNamespaceAndPath(MOD_ID, path);
	}
}
