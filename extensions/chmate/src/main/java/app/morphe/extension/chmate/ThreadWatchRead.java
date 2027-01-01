package app.morphe.extension.chmate;

import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import java.io.File;

/** Reconcile polling with native reading, without treating downloaded/patrol rows as read. */
final class ThreadWatchRead {
    static final class Location {
        final String board;
        final long id;
        Location(String board,long id) { this.board=board;this.id=id; }
        static Location from(Object info,String version) {
            if (info==null) return null;
            try {
                Object nativeBoard=RefreshTargets.nativeBoard(info,version);
                Long id=(Long)NativeFields.find(info.getClass(),version.contains("226")?"c":"e").get(info);
                return nativeBoard==null || id==null || id<=0 ? null : new Location(nativeBoard.toString(),id);
            } catch (Exception error) { return null; }
        }
    }
    static int count(Context context,ThreadWatchRules.Target target) {
        try {
            return count(context,new Location(ThreadWatchOwnPosts.board(context,target),Long.parseLong(target.id)));
        } catch (Exception unavailable) { return -1; }
    }
    static int count(Context context,Location location){
        File file=context.getDatabasePath("roidon.sqlite");
        if(file==null||!file.isFile())return -1;
        try(SQLiteDatabase db=SQLiteDatabase.openDatabase(file.getPath(),null,SQLiteDatabase.OPEN_READONLY);
            Cursor rows=db.rawQuery("SELECT read_count FROM bookmarks WHERE name=? AND created=?",
                    new String[]{location.board,Long.toString(location.id)})){
            if(rows.moveToFirst()){
                int count=rows.getInt(0);
                return count>0&&count<=9_999_999?count:-1;
            }
        } catch(Exception unavailable){
            // A missing/locked/older native store must not consume unseen responses.
        }
        return -1;
    }
    static void markThrough(Context context,Location target,int number) {
        try {
            String board=target.board;
            File file=context.getDatabasePath("roidon.sqlite");
            if (!file.isFile()) return;
            long key;
            try (SQLiteDatabase db=SQLiteDatabase.openDatabase(file.getPath(),null,SQLiteDatabase.OPEN_READWRITE)) {
                try (android.database.sqlite.SQLiteStatement update=db.compileStatement(
                        "UPDATE bookmarks SET read_count=? WHERE name=? AND created=? AND COALESCE(read_count,0)<?")) {
                    update.bindLong(1,number);
                    update.bindString(2,board);
                    update.bindLong(3,target.id);
                    update.bindLong(4,number);
                    if (update.executeUpdateDelete()==0) return;
                }
                try (Cursor row=db.rawQuery("SELECT _id,read_count FROM bookmarks WHERE name=? AND created=?",
                        new String[]{board,Long.toString(target.id)})) {
                    if (!row.moveToFirst()) return;
                    key = row.getLong(0);
                    number = row.getInt(1);
                }
            }
            long rowId=key;
            int count=number;
            new android.os.Handler(android.os.Looper.getMainLooper()).post(() ->
                    Haiagaru.publishSpeechRead(context,rowId,board,target.id,count));
        } catch (Exception error) {
            android.util.Log.w("Haiagaru","Unable to record spoken response",error);
        }
    }
    private ThreadWatchRead(){}
}
