package services.tiles;

import android.annotation.SuppressLint;
import android.app.PendingIntent;
import android.content.Intent;
import android.os.Build;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;
import io.github.bradleytt.copyfruit.R;
import services.links.ConnectionService;
import views.sends.SendView;

/// The Quick Settings button that sends the clipboard.
public final class SendTileService extends TileService {
    @Override
    public void onStartListening() {
        Tile tile = getQsTile();
        if (tile == null) return;
        tile.setState(Tile.STATE_INACTIVE);
        tile.setSubtitle(getString(ConnectionService.of(this).isConnected() ? R.string.connected : R.string.not_connected));
        tile.updateTile();
    }

    @Override
    public void onClick() {
        if (isLocked()) unlockAndRun(this::send);
        else send();
    }

    @SuppressLint("StartActivityAndCollapseDeprecated")
    private void send() {
        Intent intent = SendView.sendingClipboard(this);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startActivityAndCollapse(PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE));
        } else {
            startActivityAndCollapse(intent);
        }
    }
}
