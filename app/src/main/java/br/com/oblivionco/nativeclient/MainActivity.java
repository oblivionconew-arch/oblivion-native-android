package br.com.oblivionco.nativeclient;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayDeque;
import java.util.Deque;

import br.com.oblivionco.nativeclient.net.ConquerClient;
import br.com.oblivionco.nativeclient.ui.GameView;

public class MainActivity extends Activity implements ConquerClient.Listener {
    private FrameLayout rootLayout;
    private LinearLayout loginScreen;
    private FrameLayout gameScreen;

    private EditText etUser, etPass, etChat;
    private TextView tvLoginStatus, tvHudTop, tvChatLog;
    private Button btnLogin, btnJump;
    private GameView gameView;

    private ConquerClient client;
    private final Deque<String> chatLines = new ArrayDeque<>();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        rootLayout = new FrameLayout(this);
        rootLayout.setBackgroundColor(Color.rgb(12, 16, 26));

        buildLoginScreen();
        buildGameScreen();

        rootLayout.addView(loginScreen);
        rootLayout.addView(gameScreen);
        gameScreen.setVisibility(View.GONE);

        setContentView(rootLayout);
        client = new ConquerClient(this);
    }

    private void buildLoginScreen() {
        loginScreen = new LinearLayout(this);
        loginScreen.setOrientation(LinearLayout.VERTICAL);
        loginScreen.setGravity(Gravity.CENTER);
        loginScreen.setPadding(48, 32, 48, 32);

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        card.setPadding(40, 32, 40, 32);
        card.setBackground(roundedBg(Color.argb(235, 22, 28, 44), Color.rgb(212, 168, 67), 20));
        LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(dp(380), LinearLayout.LayoutParams.WRAP_CONTENT);
        card.setLayoutParams(cardLp);

        TextView title = new TextView(this);
        title.setText("OBLIVION-CO 7032");
        title.setTextColor(Color.rgb(245, 200, 82));
        title.setTextSize(24);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setGravity(Gravity.CENTER);
        card.addView(title);

        TextView subtitle = new TextView(this);
        subtitle.setText("Cliente Nativo Android — Servidor Sao Paulo");
        subtitle.setTextColor(Color.rgb(175, 190, 215));
        subtitle.setTextSize(12);
        subtitle.setPadding(0, 4, 0, 20);
        card.addView(subtitle);

        etUser = new EditText(this);
        etUser.setHint("Conta (ex: q)");
        etUser.setHintTextColor(Color.GRAY);
        etUser.setTextColor(Color.WHITE);
        etUser.setSingleLine(true);
        etUser.setPadding(24, 18, 24, 18);
        etUser.setBackground(roundedBg(Color.rgb(14, 18, 30), Color.rgb(80, 100, 140), 12));
        LinearLayout.LayoutParams fieldLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        fieldLp.bottomMargin = dp(12);
        card.addView(etUser, fieldLp);

        etPass = new EditText(this);
        etPass.setHint("Senha");
        etPass.setHintTextColor(Color.GRAY);
        etPass.setTextColor(Color.WHITE);
        etPass.setSingleLine(true);
        etPass.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        etPass.setPadding(24, 18, 24, 18);
        etPass.setBackground(roundedBg(Color.rgb(14, 18, 30), Color.rgb(80, 100, 140), 12));
        LinearLayout.LayoutParams passLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        passLp.bottomMargin = dp(16);
        card.addView(etPass, passLp);

        btnLogin = new Button(this);
        btnLogin.setText("ENTRAR NO JOGO");
        btnLogin.setTextColor(Color.BLACK);
        btnLogin.setTypeface(Typeface.DEFAULT_BOLD);
        btnLogin.setBackground(roundedBg(Color.rgb(235, 185, 55), Color.rgb(255, 225, 120), 14));
        btnLogin.setOnClickListener(v -> doLogin());
        card.addView(btnLogin, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(48)));

        tvLoginStatus = new TextView(this);
        tvLoginStatus.setText("Pronto para conectar em 163.176.168.106");
        tvLoginStatus.setTextColor(Color.rgb(160, 210, 255));
        tvLoginStatus.setTextSize(12);
        tvLoginStatus.setGravity(Gravity.CENTER);
        tvLoginStatus.setPadding(0, 14, 0, 0);
        card.addView(tvLoginStatus);

        loginScreen.addView(card);
    }

    private void buildGameScreen() {
        gameScreen = new FrameLayout(this);

        gameView = new GameView(this);
        gameScreen.addView(gameView, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        // Top HUD bar
        LinearLayout topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setPadding(18, 8, 18, 8);
        topBar.setBackgroundColor(Color.argb(185, 10, 14, 24));

        tvHudTop = new TextView(this);
        tvHudTop.setTextColor(Color.WHITE);
        tvHudTop.setTextSize(13);
        tvHudTop.setTypeface(Typeface.DEFAULT_BOLD);
        tvHudTop.setText("Conectando...");
        topBar.addView(tvHudTop, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        Button btnLogout = new Button(this);
        btnLogout.setText("SAIR");
        btnLogout.setTextColor(Color.WHITE);
        btnLogout.setTextSize(11);
        btnLogout.setBackground(roundedBg(Color.rgb(165, 45, 45), Color.rgb(230, 90, 90), 10));
        btnLogout.setOnClickListener(v -> {
            client.disconnect();
            showLogin();
        });
        topBar.addView(btnLogout, new LinearLayout.LayoutParams(dp(64), dp(34)));

        gameScreen.addView(topBar, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP));

        // Right HUD controls (PULAR toggle)
        LinearLayout rightHud = new LinearLayout(this);
        rightHud.setOrientation(LinearLayout.VERTICAL);
        rightHud.setPadding(0, 0, dp(14), dp(14));

        btnJump = new Button(this);
        btnJump.setText("PULAR: OFF");
        btnJump.setTextColor(Color.WHITE);
        btnJump.setTypeface(Typeface.DEFAULT_BOLD);
        btnJump.setBackground(roundedBg(Color.argb(215, 40, 48, 68), Color.rgb(140, 160, 200), 16));
        btnJump.setOnClickListener(v -> {
            boolean next = !gameView.isJumpMode();
            gameView.setJumpMode(next);
            btnJump.setText(next ? "PULAR: ON" : "PULAR: OFF");
            btnJump.setTextColor(next ? Color.BLACK : Color.WHITE);
            btnJump.setBackground(next
                    ? roundedBg(Color.rgb(250, 200, 45), Color.rgb(255, 240, 150), 16)
                    : roundedBg(Color.argb(215, 40, 48, 68), Color.rgb(140, 160, 200), 16));
        });
        rightHud.addView(btnJump, new LinearLayout.LayoutParams(dp(120), dp(48)));

        FrameLayout.LayoutParams rightLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM | Gravity.END);
        gameScreen.addView(rightHud, rightLp);

        // Bottom-left Chat overlay + Native EditText
        LinearLayout chatBox = new LinearLayout(this);
        chatBox.setOrientation(LinearLayout.VERTICAL);
        chatBox.setPadding(dp(10), dp(8), dp(10), dp(8));
        chatBox.setBackground(roundedBg(Color.argb(175, 10, 14, 24), Color.argb(90, 212, 168, 67), 12));

        ScrollView chatScroll = new ScrollView(this);
        tvChatLog = new TextView(this);
        tvChatLog.setTextColor(Color.rgb(230, 238, 250));
        tvChatLog.setTextSize(12);
        tvChatLog.setText("[Sistema] Bem-vindo ao Oblivion-CO Native!");
        chatScroll.addView(tvChatLog);
        chatBox.addView(chatScroll, new LinearLayout.LayoutParams(dp(300), dp(90)));

        LinearLayout chatInputRow = new LinearLayout(this);
        chatInputRow.setOrientation(LinearLayout.HORIZONTAL);
        chatInputRow.setPadding(0, dp(6), 0, 0);

        etChat = new EditText(this);
        etChat.setHint("Digite no chat...");
        etChat.setHintTextColor(Color.LTGRAY);
        etChat.setTextColor(Color.WHITE);
        etChat.setTextSize(13);
        etChat.setSingleLine(true);
        etChat.setImeOptions(EditorInfo.IME_ACTION_SEND);
        etChat.setPadding(14, 8, 14, 8);
        etChat.setBackground(roundedBg(Color.argb(220, 20, 26, 40), Color.rgb(90, 110, 150), 8));
        etChat.setOnEditorActionListener((v, actionId, event) -> {
            sendChatText();
            return true;
        });
        chatInputRow.addView(etChat, new LinearLayout.LayoutParams(0, dp(36), 1f));

        Button btnSend = new Button(this);
        btnSend.setText("ENVIAR");
        btnSend.setTextSize(11);
        btnSend.setTextColor(Color.BLACK);
        btnSend.setTypeface(Typeface.DEFAULT_BOLD);
        btnSend.setBackground(roundedBg(Color.rgb(80, 205, 130), Color.rgb(160, 245, 190), 8));
        btnSend.setOnClickListener(v -> sendChatText());
        LinearLayout.LayoutParams sendLp = new LinearLayout.LayoutParams(dp(72), dp(36));
        sendLp.leftMargin = dp(6);
        chatInputRow.addView(btnSend, sendLp);

        chatBox.addView(chatInputRow, new LinearLayout.LayoutParams(dp(300), LinearLayout.LayoutParams.WRAP_CONTENT));

        FrameLayout.LayoutParams chatLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM | Gravity.START);
        chatLp.leftMargin = dp(10);
        chatLp.bottomMargin = dp(10);
        gameScreen.addView(chatBox, chatLp);
    }

    private void doLogin() {
        String u = etUser.getText().toString().trim();
        String p = etPass.getText().toString();
        if (u.isEmpty() || p.isEmpty()) {
            tvLoginStatus.setText("Preencha Conta e Senha.");
            return;
        }
        btnLogin.setEnabled(false);
        tvLoginStatus.setText("Conectando...");
        client.connect(u, p);
    }

    private void sendChatText() {
        String txt = etChat.getText().toString().trim();
        if (!txt.isEmpty()) {
            client.sendChat(txt);
            etChat.setText("");
        }
    }

    private void showLogin() {
        runOnUiThread(() -> {
            gameScreen.setVisibility(View.GONE);
            loginScreen.setVisibility(View.VISIBLE);
            btnLogin.setEnabled(true);
        });
    }

    private void updateHud() {
        ConquerClient.HeroState h = client.hero;
        String map = ConquerClient.mapName(h.mapId);
        tvHudTop.setText(
                (h.name.isEmpty() ? "Hero" : h.name)
                        + "  |  " + map + " (" + h.x + ", " + h.y + ")"
                        + "  |  Gold: " + h.money
                        + "  |  CPs: " + h.cps
                        + "  |  Entidades: " + client.entities.size()
        );
    }

    @Override
    public void onStatus(String status) {
        runOnUiThread(() -> tvLoginStatus.setText(status));
    }

    @Override
    public void onLoggedIn(ConquerClient.HeroState hero) {
        runOnUiThread(() -> {
            loginScreen.setVisibility(View.GONE);
            gameScreen.setVisibility(View.VISIBLE);
            gameView.setClient(client);
            updateHud();
            Toast.makeText(this, "Bem-vindo, " + hero.name + "!", Toast.LENGTH_SHORT).show();
        });
    }

    @Override
    public void onWorldUpdated() {
        runOnUiThread(() -> {
            updateHud();
            gameView.invalidate();
        });
    }

    @Override
    public void onChatMessage(String from, String text, int chatType) {
        runOnUiThread(() -> {
            chatLines.addLast("[" + from + "] " + text);
            while (chatLines.size() > 10) chatLines.removeFirst();
            StringBuilder sb = new StringBuilder();
            for (String line : chatLines) {
                if (sb.length() > 0) sb.append('\n');
                sb.append(line);
            }
            tvChatLog.setText(sb.toString());
        });
    }

    @Override
    public void onError(String error) {
        runOnUiThread(() -> {
            tvLoginStatus.setText("Erro: " + error);
            btnLogin.setEnabled(true);
            Toast.makeText(this, error, Toast.LENGTH_LONG).show();
        });
    }

    @Override
    public void onDisconnected(String reason) {
        runOnUiThread(() -> {
            tvLoginStatus.setText(reason);
            showLogin();
        });
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (client != null) client.disconnect();
    }

    private GradientDrawable roundedBg(int fill, int stroke, int radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(dp(radiusDp));
        d.setStroke(dp(1), stroke);
        return d;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
