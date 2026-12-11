package app.morphe.extension.chmate;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;

/** External files are parsed as data only and require explicit confirmation. */
public final class SettingsImportActivity extends HaiagaruComposeActivity {
    static void chooseFile(Activity activity) {
        activity.startActivity(new Intent(activity, SettingsImportActivity.class));
    }

    @Override public void onCreate(Bundle state){
        super.onCreate(state);
        if (getIntent().getData() != null) {
            if (state == null) SettingsProfiles.load(this, getIntent().getData());
            else finish();
        } else if (state == null) {
            SettingsProfiles.open(this);
        }
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != SettingsProfiles.OPEN) return;
        if (resultCode == RESULT_OK && data != null && data.getData() != null)
            SettingsProfiles.load(this, data.getData());
        else finish();
    }
}
