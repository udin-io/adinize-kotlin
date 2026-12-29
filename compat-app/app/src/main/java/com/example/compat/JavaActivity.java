package com.example.compat;

import android.app.Activity;
import android.os.Bundle;
import android.util.Log;
import io.udin.adinize.Adinize;
import io.udin.adinize.AdinizeHttpException;
import io.udin.adinize.AdinizeLink;

/** Calls everything the library offers, from Java. */
public class JavaActivity extends Activity {
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Adinize adinize = new Adinize(this, "go.example.com");
        Log.i("compat", "install " + adinize.getInstallId());
        new Thread(() -> {
            try {
                open(adinize.link(getIntent().getData()));
                open(adinize.firstLaunchLink(false));
                adinize.signedUp(false);
                adinize.purchased("purchase-token", false);
            } catch (Exception e) {
                if (e instanceof AdinizeHttpException) {
                    Log.w("compat", "status " + ((AdinizeHttpException) e).getStatus(), e);
                }
            }
        }).start();
    }

    private void open(AdinizeLink link) {
        if (link != null) {
            Log.i("compat", link.getSlug() + " " + link.getPath() + " " + link.getCampaign().get("utm_source"));
        }
    }
}
