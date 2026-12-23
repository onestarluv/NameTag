package org.alexdev.unlimitednametags.nametags;

import org.bukkit.entity.Player;
import org.bukkit.metadata.MetadataValue;
import org.bukkit.plugin.Plugin;

import java.util.Set;

public final class HealthBarVisibility {
    private static final String VISIBLE_PLAYER_BARS = "kokonut_hpbar.visible_player_bars";

    private HealthBarVisibility() {
    }

    public static Set<?> targets(Player viewer) {
        for (MetadataValue metadata : viewer.getMetadata(VISIBLE_PLAYER_BARS)) {
            final Plugin source = metadata.getOwningPlugin();
            if (source != null && source.isEnabled() && source.getName().equals("kokonut_hpbar")
                    && metadata.value() instanceof Set<?> targets) {
                return targets;
            }
        }
        return Set.of();
    }
}
