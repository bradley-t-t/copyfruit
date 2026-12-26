package views.sends;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipDescription;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.widget.Toast;
import io.github.bradleytt.copyfruit.R;
import models.clips.Clip;
import services.clipboards.HandedCopyService;
import services.files.FileContentService;
import services.links.BackgroundService;
import services.links.ConnectionService;
import views.setups.SetupView;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/// Sends one copy to the other devices and closes. It shows nothing of its own, but Android lets
/// an app read the clipboard only while it has the screen, so it has to take it for a moment.
public final class SendView extends Activity {
    private static final String CLIPBOARD = "io.github.bradleytt.copyfruit.SEND_CLIPBOARD";
    private boolean isTaken;

    /// Work that opens a copy while this screen is still up.
    private interface Source {
        HandedCopyService open() throws IOException;
    }

    public static Intent sendingClipboard(Context context) {
        return new Intent(context, SendView.class).setAction(CLIPBOARD)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION);
    }

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        if (!ConnectionService.of(this).isPaired()) {
            startActivity(new Intent(this, SetupView.class));
            finish();
            return;
        }
        BackgroundService.start(this);
        ConnectionService.of(this).prepare();
        Intent intent = getIntent();
        String action = intent.getAction() == null ? "" : intent.getAction();
        switch (action) {
            case Intent.ACTION_PROCESS_TEXT -> sendSelection(intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT));
            case Intent.ACTION_SEND, Intent.ACTION_SEND_MULTIPLE -> sendShared(intent);
            default -> {
                // The clipboard opens once this screen has the focus.
            }
        }
    }

    @Override
    public void onWindowFocusChanged(boolean isFocused) {
        if (!isFocused || isTaken || isFinishing() || !CLIPBOARD.equals(getIntent().getAction())) return;
        ClipData data = getSystemService(ClipboardManager.class).getPrimaryClip();
        if (data == null || data.getItemCount() == 0) {
            leave(R.string.nothing_copied);
        } else if (isPrivate(data.getDescription())) {
            leave(R.string.private_copy);
        } else if (data.getItemAt(0).getUri() != null && FileContentService.AUTHORITY.equals(data.getItemAt(0).getUri().getAuthority())) {
            leave(R.string.already_there);
        } else {
            send(() -> HandedCopyService.of(this, data));
        }
    }

    /// The text also goes on this phone's clipboard, so this takes the place of Copy.
    private void sendSelection(CharSequence selected) {
        if (selected == null || selected.length() == 0) {
            leave(R.string.nothing_copied);
            return;
        }
        getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText("Copyfruit", selected));
        send(() -> new HandedCopyService(this, selected.toString(), null, List.of()));
    }

    private void sendShared(Intent intent) {
        List<Uri> files = new ArrayList<>();
        if (Intent.ACTION_SEND_MULTIPLE.equals(intent.getAction())) {
            List<Uri> several = intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri.class);
            if (several != null) files.addAll(several);
        } else {
            Uri one = intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri.class);
            if (one != null) files.add(one);
        }
        // An address of any other kind could name one of this app's own files.
        files.removeIf(file -> !"content".equals(file.getScheme()) || FileContentService.AUTHORITY.equals(file.getAuthority()));
        CharSequence text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT);
        if (files.isEmpty() && (text == null || text.length() == 0)) {
            leave(R.string.nothing_copied);
            return;
        }
        String html = files.isEmpty() ? intent.getStringExtra(Intent.EXTRA_HTML_TEXT) : null;
        send(() -> new HandedCopyService(this, text == null ? null : text.toString(), html, files));
    }

    private void send(Source source) {
        isTaken = true;
        ConnectionService connection = ConnectionService.of(this);
        new Thread(() -> {
            try (HandedCopyService copy = source.open()) {
                runOnUiThread(this::finish);
                Clip clip = copy.read(connection.received());
                int result = clip.isEmpty() ? R.string.nothing_copied : connection.send(clip) ? R.string.sending : R.string.sending_later;
                runOnUiThread(() -> leave(result));
            } catch (IOException | RuntimeException e) {
                runOnUiThread(() -> leave(R.string.not_sent));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }, "read").start();
    }

    private void leave(int message) {
        Toast.makeText(getApplicationContext(), message, Toast.LENGTH_SHORT).show();
        finish();
    }

    private static boolean isPrivate(ClipDescription description) {
        return description.getExtras() != null && description.getExtras().getBoolean(ClipDescription.EXTRA_IS_SENSITIVE);
    }
}
