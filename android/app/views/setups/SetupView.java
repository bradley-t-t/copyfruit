package views.setups;

import android.Manifest;
import android.app.Activity;
import android.app.StatusBarManager;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Insets;
import android.graphics.drawable.Icon;
import android.net.Uri;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import io.github.bradleytt.copyfruit.BuildConfig;
import io.github.bradleytt.copyfruit.R;
import services.links.BackgroundService;
import services.links.ConnectionService;
import services.pairings.PairingGuestService.PairingException;
import services.tiles.SendTileService;
import services.updates.ReleaseService;
import utils.pairings.PasscodeUtility;

import java.io.IOException;
import java.util.Optional;

/// The app's one screen. It connects the phone, then says whether it is connected and how to send.
public final class SetupView extends Activity {
    private static final String GUIDE = "https://bradley-t-t.github.io/copyfruit/#android";
    private static final String PAIRING = "pairing";
    private static final float LARGE_TEXT = 1.3f;
    private final Runnable onChange = () -> runOnUiThread(this::draw);
    private ConnectionService connection;
    private EditText code;
    private EditText address;
    private Button connect;
    private boolean isPairingWanted;
    private boolean isBusy;

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        connection = ConnectionService.of(this);
        isPairingWanted = saved != null && saved.getBoolean(PAIRING);
        setContentView(R.layout.setup);
        code = findViewById(R.id.code);
        address = findViewById(R.id.address);
        connect = findViewById(R.id.connect);
        connect.setOnClickListener(view -> join());
        code.setOnEditorActionListener((view, action, event) -> joinOn(action));
        address.setOnEditorActionListener((view, action, event) -> joinOn(action));
        findViewById(R.id.back).setOnClickListener(view -> setPairingWanted(false));
        findViewById(R.id.pair_again).setOnClickListener(view -> setPairingWanted(true));
        findViewById(R.id.add_tile).setOnClickListener(view -> addTile());
        findViewById(R.id.guide).setOnClickListener(view -> browse(GUIDE));
        findViewById(R.id.update).setOnClickListener(view -> browse(ReleaseService.DOWNLOAD));
        this.<TextView>findViewById(R.id.version).setText(getString(R.string.version, BuildConfig.VERSION_NAME));
        findViewById(R.id.page).setOnApplyWindowInsetsListener((page, insets) -> {
            Insets edges = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
            page.setPadding(edges.left, edges.top, edges.right, edges.bottom);
            return WindowInsets.CONSUMED;
        });
        if (getResources().getConfiguration().fontScale > LARGE_TEXT) stackFooter();
        new Thread(this::checkForUpdate, "update").start();
    }

    @Override
    protected void onStart() {
        super.onStart();
        if (connection.isPaired()) BackgroundService.start(this);
        // The next try can be a minute away, too long for someone who is looking.
        if (!connection.isConnected()) connection.prepare();
        connection.listen(onChange);
        draw();
    }

    @Override
    protected void onStop() {
        connection.ignore(onChange);
        super.onStop();
    }

    @Override
    protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putBoolean(PAIRING, isPairingWanted);
    }

    private void draw() {
        boolean isPaired = connection.isPaired();
        boolean isJoining = !isPaired || isPairingWanted;
        boolean isConnected = connection.isConnected();
        boolean isOutdated = connection.isOutdated();
        show(R.id.join, isJoining);
        show(R.id.back, isPaired);
        show(R.id.home, !isJoining);
        this.<TextView>findViewById(R.id.title).setText(isJoining ? R.string.join_title : isConnected ? R.string.shared_title : isOutdated ? R.string.outdated_title : R.string.search_title);
        this.<TextView>findViewById(R.id.text).setText(isJoining ? R.string.join_text : isConnected ? R.string.shared_text : isOutdated ? R.string.outdated_text : R.string.search_text);
        TextView status = findViewById(R.id.status);
        status.setText(isConnected ? R.string.connected : R.string.not_connected);
        status.setTextColor(getColor(isConnected ? R.color.good : R.color.quiet));
        code.setEnabled(!isBusy);
        address.setEnabled(!isBusy);
        connect.setEnabled(!isBusy);
        connect.setText(isBusy ? R.string.connecting : R.string.connect);
    }

    /// Beside the links, large text leaves the version too little room to be read.
    private void stackFooter() {
        LinearLayout footer = findViewById(R.id.footer);
        footer.setOrientation(LinearLayout.VERTICAL);
        footer.setGravity(Gravity.START);
        View version = findViewById(R.id.version);
        version.setLayoutParams(new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        for (int link : new int[]{R.id.update, R.id.guide}) {
            View button = findViewById(link);
            button.setPaddingRelative(0, button.getPaddingTop(), button.getPaddingEnd(), button.getPaddingBottom());
        }
    }

    private void setPairingWanted(boolean isWanted) {
        isPairingWanted = isWanted;
        explain(0);
        draw();
    }

    private boolean joinOn(int action) {
        if (action != EditorInfo.IME_ACTION_GO) return false;
        join();
        return true;
    }

    private void join() {
        if (isBusy) return;
        String digits = PasscodeUtility.parse(code.getText().toString());
        if (digits == null) {
            explain(R.string.short_code);
            return;
        }
        String typed = address.getText().toString();
        isBusy = true;
        explain(0);
        draw();
        new Thread(() -> {
            int problem = 0;
            try {
                connection.join(digits, typed);
            } catch (PairingException e) {
                problem = switch (e.problem()) {
                    case WRONG_CODE -> R.string.wrong_code;
                    case NO_DEVICE -> R.string.no_computer;
                    case UNREACHABLE -> R.string.unreachable;
                    case NO_NETWORK -> R.string.no_network;
                    case OUTDATED -> R.string.outdated_text;
                };
            } catch (IOException | RuntimeException e) {
                problem = R.string.not_saved;
            }
            int found = problem;
            runOnUiThread(() -> joined(found));
        }, "join").start();
    }

    private void joined(int problem) {
        isBusy = false;
        explain(problem);
        if (problem == R.string.no_computer || problem == R.string.unreachable) show(R.id.address_part, true);
        if (problem == 0) {
            isPairingWanted = false;
            code.setText("");
            if (!isFinishing() && !isDestroyed()) BackgroundService.start(this);
            if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 0);
            }
        }
        draw();
    }

    @Override
    public void onRequestPermissionsResult(int request, String[] permissions, int[] results) {
        if (connection.isPaired()) BackgroundService.start(this);
    }

    private void explain(int problem) {
        TextView label = findViewById(R.id.problem);
        label.setText(problem == 0 ? "" : getString(problem));
        show(R.id.problem, problem != 0);
    }

    private void addTile() {
        getSystemService(StatusBarManager.class).requestAddTileService(new ComponentName(this, SendTileService.class),
                getString(R.string.send_clipboard), Icon.createWithResource(this, R.drawable.mark), getMainExecutor(), result -> { });
    }

    private void checkForUpdate() {
        try {
            Optional<String> newer = ReleaseService.newer();
            if (newer.isEmpty()) return;
            runOnUiThread(() -> {
                this.<TextView>findViewById(R.id.version).setText(getString(R.string.newer_version, newer.get()));
                show(R.id.update, true);
            });
        } catch (IOException e) {
            // Offline, or GitHub is busy. The next time the app opens asks again.
        }
    }

    private void browse(String target) {
        startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(target)));
    }

    private void show(int id, boolean isShown) {
        findViewById(id).setVisibility(isShown ? View.VISIBLE : View.GONE);
    }
}
