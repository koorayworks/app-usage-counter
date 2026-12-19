package jp.kooray.firetvwatch;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.os.Bundle;
import android.provider.Settings;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

public class MainActivity extends Activity {
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        SharedPreferences p = WatchService.prefs(this);
        Intent intent = getIntent();
        if (intent != null) {
            String tablet = intent.getStringExtra("tablet");
            String token = intent.getStringExtra("token");
            if (tablet != null && token != null) {
                p.edit().putString("tablet", tablet)
                        .putString("token", token).apply();
            }
        }

        startService(new Intent(this, WatchService.class));

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.rgb(16, 18, 24));
        root.setPadding(64, 48, 64, 48);

        TextView title = new TextView(this);
        title.setText("YouTube監視");
        title.setTextColor(Color.WHITE);
        title.setTextSize(32);
        root.addView(title);

        TextView body = new TextView(this);
        body.setTextColor(Color.rgb(230, 233, 240));
        body.setTextSize(20);
        String tablet = p.getString("tablet", "(未設定)");
        body.setText("\n送信先タブレット: " + tablet
                + "\n\nYouTubeが最前面で画面が点いている間、"
                + "タブレットへ記録を送ります。\n"
                + "初回は「使用状況へのアクセス」でこのアプリを許可してください。");
        root.addView(body);

        Button usage = new Button(this);
        usage.setText("使用状況へのアクセスを開く");
        usage.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                startActivity(new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS));
            }
        });
        root.addView(usage);

        setContentView(root);
    }
}
