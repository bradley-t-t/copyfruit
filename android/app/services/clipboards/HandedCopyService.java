package services.clipboards;

import android.content.ClipData;
import android.content.ContentResolver;
import android.content.Context;
import android.content.res.AssetFileDescriptor;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.ImageDecoder;
import android.net.Uri;
import android.provider.OpenableColumns;
import android.webkit.MimeTypeMap;
import constants.transport.TransportConstants;
import models.clips.Clip;
import services.files.ReceivedFileService;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/// A copy the user hands over, from the clipboard or another app's share menu. Android lets this
/// app open its files only while the screen that received them is up. An opened file stays readable
/// after that, so open everything first and read it in the background.
public final class HandedCopyService implements AutoCloseable {
    private static final int BLOCK = 64 * 1024;
    private final String text;
    private final String html;
    private final List<Opened> opened = new ArrayList<>();

    private record Opened(String name, String type, AssetFileDescriptor content) {
    }

    /// Throws IOException when another app does not let one of its files be opened.
    public HandedCopyService(Context context, String text, String html, List<Uri> files) throws IOException {
        this.text = text;
        this.html = html;
        try {
            for (Uri file : files) opened.add(open(context.getContentResolver(), file));
        } catch (IOException | RuntimeException e) {
            close();
            throw e instanceof IOException problem ? problem : new IOException(e);
        }
    }

    public static HandedCopyService of(Context context, ClipData data) throws IOException {
        List<Uri> files = new ArrayList<>();
        List<String> lines = new ArrayList<>();
        String html = null;
        for (int i = 0; i < data.getItemCount(); i++) {
            ClipData.Item item = data.getItemAt(i);
            boolean isFile = item.getUri() != null && ContentResolver.SCHEME_CONTENT.equals(item.getUri().getScheme());
            if (isFile) {
                files.add(item.getUri());
            } else {
                CharSequence line = item.coerceToText(context);
                if (line != null && line.length() > 0) lines.add(line.toString());
                if (data.getItemCount() == 1) html = item.getHtmlText();
            }
        }
        return new HandedCopyService(context, lines.isEmpty() ? null : String.join("\n", lines), html, files);
    }

    /// One picture is sent as an image, which pastes into a document or a chat. Anything else goes
    /// as files. Throws IOException when the copy is too large or cannot be read.
    public Clip read(ReceivedFileService received) throws IOException {
        if (opened.isEmpty()) return new Clip(text, html, null, null, null);
        if (opened.size() == 1 && isPicture(opened.get(0))) return new Clip(null, null, null, picture(opened.get(0)), null);
        Path copy = received.begin();
        try {
            List<Path> files = new ArrayList<>();
            long left = TransportConstants.MAX_FILE_BYTES;
            for (Opened file : opened) {
                Path target = free(copy, file.name());
                left -= store(file, target, left);
                files.add(target);
            }
            return Clip.ofFiles(files, false);
        } catch (IOException | RuntimeException e) {
            ReceivedFileService.delete(copy);
            throw e;
        } finally {
            received.finish(copy);
        }
    }

    @Override
    public void close() {
        for (Opened file : opened) {
            try {
                file.content().close();
            } catch (IOException e) {
                // Nothing was written to it, so nothing is lost.
            }
        }
    }

    private static Opened open(ContentResolver content, Uri address) throws IOException {
        String type = content.getType(address);
        if (type == null) type = "application/octet-stream";
        AssetFileDescriptor file = content.openAssetFileDescriptor(address, "r");
        if (file == null) throw new IOException("Nothing is there");
        return new Opened(name(content, address, type), type, file);
    }

    private static String name(ContentResolver content, Uri address, String type) {
        try (Cursor row = content.query(address, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (row != null && row.moveToFirst() && row.getString(0) != null) return row.getString(0);
        } catch (RuntimeException e) {
            // Some apps do not tell a file's name, or refuse the question.
        }
        String ending = MimeTypeMap.getSingleton().getExtensionFromMimeType(type);
        return ending == null ? "file" : "file." + ending;
    }

    /// An animated picture stops moving as an image, so it stays a file.
    private static boolean isPicture(Opened file) {
        return file.type().startsWith("image/") && !file.type().equals("image/gif") && !file.type().equals("image/svg+xml");
    }

    private static byte[] picture(Opened file) throws IOException {
        Bitmap picture = ImageDecoder.decodeBitmap(ImageDecoder.createSource(file::content),
                (decoder, info, source) -> decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE));
        ByteArrayOutputStream png = new ByteArrayOutputStream();
        picture.compress(Bitmap.CompressFormat.PNG, 100, png);
        picture.recycle();
        return png.toByteArray();
    }

    private static Path free(Path copy, String name) throws IOException {
        Path target = ReceivedFileService.place(copy, name.replace('/', '_'));
        String plain = target.getFileName().toString();
        int dot = plain.lastIndexOf('.');
        String stem = dot > 0 ? plain.substring(0, dot) : plain;
        String ending = dot > 0 ? plain.substring(dot) : "";
        for (int number = 2; Files.exists(target); number++) target = copy.resolve(stem + " " + number + ending);
        return target;
    }

    private static long store(Opened file, Path target, long limit) throws IOException {
        long total = 0;
        byte[] block = new byte[BLOCK];
        try (InputStream from = file.content().createInputStream(); OutputStream to = Files.newOutputStream(target)) {
            for (int read = from.read(block); read >= 0; read = from.read(block)) {
                total += read;
                if (total > limit) throw new IOException("The copy is too large");
                to.write(block, 0, read);
            }
        }
        return total;
    }
}
