package services.files;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import android.webkit.MimeTypeMap;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Locale;

/// Lets the app a copy is pasted into read the files of that copy, and nothing else here. Android
/// grants that app the right when it pastes.
public final class FileContentService extends ContentProvider {
    public static final String AUTHORITY = "io.github.bradleytt.copyfruit.files";
    private static final String UNKNOWN = "application/octet-stream";

    /// The address of a file inside a received copy.
    public static Uri address(Context context, Path file) {
        Uri.Builder address = new Uri.Builder().scheme("content").authority(AUTHORITY);
        for (Path part : folder(context).toPath().relativize(file)) address.appendPath(part.toString());
        return address.build();
    }

    public static String type(Path file) {
        String name = file.getFileName().toString();
        String type = MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substring(name.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT));
        return type == null ? UNKNOWN : type;
    }

    @Override
    public boolean onCreate() {
        return true;
    }

    @Override
    public String getType(Uri address) {
        try {
            return type(file(address).toPath());
        } catch (FileNotFoundException e) {
            return null;
        }
    }

    @Override
    public ParcelFileDescriptor openFile(Uri address, String mode) throws FileNotFoundException {
        if (!mode.equals("r")) throw new FileNotFoundException("A copy cannot be changed");
        return ParcelFileDescriptor.open(file(address), ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override
    public Cursor query(Uri address, String[] columns, String filter, String[] values, String order) {
        MatrixCursor rows = new MatrixCursor(new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE});
        try {
            File file = file(address);
            rows.addRow(new Object[]{file.getName(), file.length()});
        } catch (FileNotFoundException e) {
            // An empty answer says that a newer copy replaced this one.
        }
        return rows;
    }

    @Override
    public Uri insert(Uri address, ContentValues values) {
        throw new UnsupportedOperationException();
    }

    @Override
    public int delete(Uri address, String filter, String[] values) {
        throw new UnsupportedOperationException();
    }

    @Override
    public int update(Uri address, ContentValues values, String filter, String[] filterValues) {
        throw new UnsupportedOperationException();
    }

    private File file(Uri address) throws FileNotFoundException {
        try {
            File folder = folder(getContext()).getCanonicalFile();
            File file = new File(folder, String.join("/", address.getPathSegments())).getCanonicalFile();
            if (!file.toPath().startsWith(folder.toPath()) || !file.isFile()) throw new FileNotFoundException("That copy is gone");
            return file;
        } catch (FileNotFoundException e) {
            throw e;
        } catch (IOException e) {
            throw new FileNotFoundException(e.getMessage());
        }
    }

    private static File folder(Context context) {
        return new File(context.getFilesDir(), "received");
    }
}
