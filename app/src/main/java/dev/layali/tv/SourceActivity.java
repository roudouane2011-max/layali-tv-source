package dev.layali.tv;

import android.os.Bundle;

/** Legacy host for the reusable source form (deep links / old entry
 *  points). The merged Sources page embeds SourceFormView directly. */
public class SourceActivity extends LayaliActivity {
    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().setStatusBarColor(Theme.BG);
        getWindow().setNavigationBarColor(Theme.BG);
        SourceFormView form = new SourceFormView(this, new Runnable() {
            @Override public void run() { finish(); }
        });
        Theme.applyBackground(form);
        int editIndex = getIntent().getIntExtra("editIndex", -2);
        if (editIndex >= 0) form.loadForEdit(editIndex);
        else if (editIndex == -2) {
            Source active = StoreSources.loadSource();
            int idx = StoreSources.activeSourceIndex();
            if (active != null && idx >= 0) form.loadForEdit(idx);
        }
        setContentView(form);
    }
}
