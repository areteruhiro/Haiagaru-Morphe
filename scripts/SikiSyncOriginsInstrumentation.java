package app.morphe.extension.chmate;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.os.Bundle;
import java.io.File;
import java.io.ByteArrayInputStream;
import java.util.List;

/** Regression checks for ChMate-to-Siki origin seeding and legacy sync baselines. */
public final class SikiSyncOriginsInstrumentation extends Instrumentation {
    @Override public void onCreate(Bundle arguments) { super.onCreate(arguments); start(); }

    @Override public void onStart() {
        Bundle result = new Bundle();
        try {
            Context context = getTargetContext();
            clearState(context);
            SikiSyncSnapshot.Entry first = entry("1797770001", 1797770010000L, 2, 12);
            SikiSyncOrigins.Local seeded = SikiSyncOrigins.beforeImport(context,
                    SikiSyncSnapshot.encode(List.of(first)), List.of(), 0);
            assertRows(seeded, 1, first.url, 2, 12, "first sync without remote files");
            SikiSyncOrigins.Local retry = SikiSyncOrigins.beforeImport(context,
                    SikiSyncSnapshot.encode(List.of(first)), List.of(), 0);
            assertRows(retry, 1, first.url, 2, 12, "retry retains phone origin");

            clearState(context);
            SikiSyncSnapshot.Entry shared = entry("1797770002", 1797770000000L, 0, 5);
            SikiSyncSnapshot.Entry advanced = entry("1797770002", 1797770000000L, 2, 8);
            SikiSyncOrigins.Local fieldAdvance = SikiSyncOrigins.beforeImport(context,
                    SikiSyncSnapshot.encode(List.of(advanced)), List.of(shared), 1797770005000L);
            assertRows(fieldAdvance, 1, advanced.url, 2, 8, "star/read advance after legacy sync");

            clearState(context);
            SikiSyncSnapshot.Entry old = entry("1797770003", 1797770000000L, 0, 5);
            SikiSyncOrigins.Local oldBaseline = SikiSyncOrigins.beforeImport(context,
                    SikiSyncSnapshot.encode(List.of(old)), List.of(), 1797770005000L);
            assertRows(oldBaseline, 0, null, 0, -1, "old history remains unclassified");

            result.putString("result", "PASS first sync seeding, retry idempotency, field advances, and legacy baseline");
            finish(Activity.RESULT_OK, result);
        } catch (Throwable error) {
            result.putString("error", android.util.Log.getStackTraceString(error));
            finish(Activity.RESULT_CANCELED, result);
        }
    }

    private static SikiSyncSnapshot.Entry entry(String id, long opened, int star, int read) {
        return new SikiSyncSnapshot.Entry("https://egg.5ch.io/test/read.cgi/software/" + id + "/",
                "origin regression " + id, opened, star, read, opened);
    }

    private static void assertRows(SikiSyncOrigins.Local local, int count, String url, int star,
                                   int read, String label) throws Exception {
        List<SikiSyncSnapshot.Entry> rows = SikiSyncSnapshot.read(new ByteArrayInputStream(local.data));
        if (rows.size() != count) throw new AssertionError(label + ": expected " + count + " rows, got " + rows.size());
        if (count > 0) {
            SikiSyncSnapshot.Entry row = rows.get(0);
            if (!url.equals(row.url) || row.bookmarkStar != star || row.readCount != read)
                throw new AssertionError(label + ": wrong origin row values");
        }
    }

    private static void clearState(Context context) {
        delete(new File(context.getNoBackupFilesDir(), "siki-mega-sync"));
    }

    private static void delete(File file) {
        if (!file.exists()) return;
        File[] children = file.listFiles();
        if (children != null) for (File child : children) delete(child);
        if (!file.delete()) throw new IllegalStateException("could not reset test origin state");
    }
}
