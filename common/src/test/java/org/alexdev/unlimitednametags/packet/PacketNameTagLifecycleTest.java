package org.alexdev.unlimitednametags.packet;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.PacketEventsAPI;
import com.github.retrooper.packetevents.manager.server.ServerVersion;
import com.github.retrooper.packetevents.protocol.player.User;
import com.github.retrooper.packetevents.settings.PacketEventsSettings;
import com.github.retrooper.packetevents.wrapper.PacketWrapper;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityMetadata;
import me.tofaa.entitylib.meta.Metadata;
import me.tofaa.entitylib.meta.display.AbstractDisplayMeta;
import me.tofaa.entitylib.meta.display.TextDisplayMeta;
import me.tofaa.entitylib.wrapper.WrapperEntity;
import org.alexdev.unlimitednametags.config.Settings;
import org.alexdev.unlimitednametags.platform.*;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.*;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class PacketNameTagLifecycleTest {
    private final UUID owner = UUID.randomUUID();
    private final UUID viewer = UUID.randomUUID();
    private final NametagRuntime runtime = mock(NametagRuntime.class);
    private final NametagPlatformBridge platform = mock(NametagPlatformBridge.class);
    private final PacketNameTag row = new PacketNameTag(runtime, platform, mock(NametagMaterialBridge.class),
            owner, Settings.DisplayGroup.builder().build()) {
        protected Function<User, WrapperEntity> buildBaseSupplier() { return user -> mock(WrapperEntity.class); }
        protected void applyViewerOwnerMetadata(WrapperEntity a, WrapperEntity b) {}
        protected void appendTypeProperties(Map<String, String> properties, AbstractDisplayMeta meta) {}
    };

    private WrapperEntity allocated(boolean spawned, boolean viewing) {
        WrapperEntity wrapper = mock(WrapperEntity.class);
        when(wrapper.isSpawned()).thenReturn(spawned);
        when(wrapper.getViewers()).thenReturn(viewing ? Set.of(viewer) : Set.of());
        row.getPerPlayerEntity().getEntities().put(viewer, wrapper);
        return wrapper;
    }

    @Test void metadataOnlyWrapperIsNotVisible() {
        allocated(false, false);
        assertFalse(row.canViewerSee(viewer));
        assertTrue(row.getViewers().isEmpty());
    }

    @Test void spawnedWithoutViewerIsNotVisible() {
        allocated(true, false);
        assertFalse(row.canViewerSee(viewer));
    }

    @Test void spawnedViewerRemainsVisible() {
        allocated(true, true);
        assertTrue(row.canViewerSee(viewer));
    }

    @Test void quitReleasesWrapperBeforeForgettingItEvenIfUserIsUnavailable() {
        WrapperEntity wrapper = allocated(true, true);
        row.handleQuit(viewer);
        verify(wrapper).removeViewer(viewer);
        verify(wrapper).remove();
        assertTrue(row.getPerPlayerEntity().getEntities().isEmpty());
    }

    @Test void blockedViewerStillGetsDestroyedOnHide() {
        WrapperEntity wrapper = allocated(true, true);
        row.getBlocked().add(viewer);
        row.hideFromViewer(viewer);
        verify(wrapper).removeViewer(viewer);
        assertTrue(row.getPerPlayerEntity().getEntities().isEmpty());
    }

    @Test void delayedMountCannotRunForDetachedViewer() {
        User user = mock(User.class);
        when(user.getUUID()).thenReturn(viewer);
        row.sendPassengersPacket(user);
        verify(runtime, never()).sendPassengersPacket(any(), any());
    }

    @Test void removedRowCannotAllocateOrShowAgain() {
        User user = mock(User.class);
        when(user.getUUID()).thenReturn(viewer);
        when(platform.resolveUser(viewer)).thenReturn(user);
        when(platform.isEligibleToShow(any(), any(), anyBoolean(), anyBoolean())).thenReturn(true);
        row.remove();
        row.showToViewer(viewer);
        assertTrue(row.getPerPlayerEntity().getEntities().isEmpty());
        verify(runtime, never()).runTaskLaterAsync(any(), anyLong());
    }
    @Test void visibleCurrentSessionCanRequestMount() {
        allocated(true, true);
        User user = mock(User.class);
        when(user.getUUID()).thenReturn(viewer);
        when(platform.resolveUser(viewer)).thenReturn(user);
        row.sendPassengersPacket(user);
        verify(runtime).sendPassengersPacket(user, owner);
    }

    @Test void oldConnectionCannotMountRowsInNewSession() {
        allocated(true, true);
        User oldUser = mock(User.class);
        when(oldUser.getUUID()).thenReturn(viewer);
        when(platform.resolveUser(viewer)).thenReturn(mock(User.class));
        row.sendPassengersPacket(oldUser);
        verify(runtime, never()).sendPassengersPacket(any(), any());
    }

    @Test void removedRowRejectsMetadataAllocation() {
        User user = mock(User.class);
        when(user.getUUID()).thenReturn(viewer);
        row.remove();
        row.modifyEntity(user, entity -> fail("Removed generation was modified"));
        assertTrue(row.getPerPlayerEntity().getEntities().isEmpty());
    }

    @Test void healthBarKeepsRowMountedAndRestoresItAfterwards() {
        WrapperEntity wrapper = allocated(true, true);
        mockPacketEvents();
        TextDisplayMeta meta = new TextDisplayMeta(1, new Metadata(1));
        meta.setViewRange(0.75f);
        MetadataFlushHelper.clearPending(meta.getMetadata());
        when(wrapper.getEntityMeta()).thenReturn(meta);
        User user = mock(User.class);
        when(user.getUUID()).thenReturn(viewer);
        when(platform.resolveUser(viewer)).thenReturn(user);
        when(platform.isHealthBarVisible(viewer)).thenReturn(true);

        row.hideForHealthBar(viewer);
        row.hideForHealthBar(viewer);

        // Still riding the owner: the client would draw the vanilla name otherwise.
        assertTrue(row.canViewerSee(viewer));
        verify(wrapper, never()).removeViewer(viewer);
        verify(wrapper, never()).remove();
        var sent = ArgumentCaptor.forClass(PacketWrapper.class);
        verify(wrapper, times(1)).sendPacketToViewers(sent.capture());
        var data = ((WrapperPlayServerEntityMetadata) sent.getValue()).getEntityMetadata();
        assertEquals(1, data.size());
        assertEquals(17, data.getFirst().getIndex());
        assertEquals(0f, data.getFirst().getValue());
        assertEquals(0.75f, meta.getViewRange());

        // Nothing may redraw the row while the bar is up.
        row.restoreEndedHealthBars();
        assertFalse(row.flushViewerMetadata(viewer, true));
        row.flushAllViewers(true);
        verify(wrapper, never()).refresh();

        when(platform.isHealthBarVisible(viewer)).thenReturn(false);
        row.restoreEndedHealthBars();
        row.restoreEndedHealthBars();
        verify(wrapper, times(1)).refresh();
    }

    private static void mockPacketEvents() {
        PacketEventsAPI<?> api = mock(PacketEventsAPI.class, RETURNS_DEEP_STUBS);
        when(api.getSettings()).thenReturn(new PacketEventsSettings());
        when(api.getServerManager().getVersion()).thenReturn(ServerVersion.getLatest());
        PacketEvents.setAPI(api);
    }

    @Test void releasedViewerIsNoLongerHiddenByHealthBar() {
        allocated(true, true);
        row.hideForHealthBar(viewer);
        assertTrue(row.getHealthBarHidden().contains(viewer));
        row.hideFromViewer(viewer);
        assertTrue(row.getHealthBarHidden().isEmpty());
    }
}
