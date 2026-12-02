package br.com.oblivionco.nativeclient;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.SharedPreferences;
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
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayDeque;
import java.util.Deque;

import br.com.oblivionco.nativeclient.map.DMapLoader;
import br.com.oblivionco.nativeclient.net.ConquerClient;
import br.com.oblivionco.nativeclient.ui.GameView;

public class MainActivity extends Activity implements ConquerClient.Listener {
    private static final String PREFS_NAME = "oblivion_prefs";

    private FrameLayout rootLayout;
    private FrameLayout loginScreen;
    private FrameLayout gameScreen;

    private EditText etUser, etPass, etChat;
    private CheckBox cbRemember;
    private TextView tvLoginStatus, tvHudHero, tvHudMap, tvHudWallet, tvHpText, tvMpText, tvChatLog;
    private ProgressBar pbHp, pbMp;
    private Button btnLogin, btnJump;
    private LinearLayout chatLogPanel;
    private GameView gameView;

    private ConquerClient client;
    private DMapLoader mapLoader;
    private final Deque<String> chatLines = new ArrayDeque<>();
    private AlertDialog currentNpcDialog;
    private boolean chatExpanded = true;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        mapLoader = new DMapLoader(this);
        rootLayout = new FrameLayout(this);
        rootLayout.setBackgroundColor(Color.rgb(10, 14, 24));

        buildLoginScreen();
        buildGameScreen();

        rootLayout.addView(loginScreen);
        rootLayout.addView(gameScreen);
        gameScreen.setVisibility(View.GONE);

        setContentView(rootLayout);
        client = new ConquerClient(this);
    }

    private void buildLoginScreen() {
        loginScreen = new FrameLayout(this);

        // Background art from Oblivion-CO PC client
        ImageView bg = new ImageView(this);
        bg.setImageResource(R.drawable.login_bg);
        bg.setScaleType(ImageView.ScaleType.CENTER_CROP);
        loginScreen.addView(bg, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        View scrim = new View(this);
        scrim.setBackgroundColor(Color.argb(120, 8, 10, 18));
        loginScreen.addView(scrim, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        LinearLayout centerWrap = new LinearLayout(this);
        centerWrap.setOrientation(LinearLayout.VERTICAL);
        centerWrap.setGravity(Gravity.CENTER);
        centerWrap.setPadding(32, 20, 32, 20);

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        card.setPadding(34, 24, 34, 24);
        card.setBackground(roundedBg(Color.argb(215, 16, 18, 28), Color.rgb(218, 170, 62), 18));

        TextView title = new TextView(this);
        title.setText("OBLIVION-CO");
        title.setTextColor(Color.rgb(255, 210, 85));
        title.setTextSize(24);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setGravity(Gravity.CENTER);
        card.addView(title);

        TextView subtitle = new TextView(this);
        subtitle.setText("Mobile Nativo 7032 • Servidor Sao Paulo");
        subtitle.setTextColor(Color.rgb(195, 210, 232));
        subtitle.setTextSize(12);
        subtitle.setPadding(0, 2, 0, 14);
        card.addView(subtitle);

        SharedPreferences prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);

        etUser = new EditText(this);
        etUser.setHint("Conta");
        etUser.setText(prefs.getString("user", ""));
        etUser.setHintTextColor(Color.GRAY);
        etUser.setTextColor(Color.WHITE);
        etUser.setSingleLine(true);
        etUser.setPadding(20, 14, 20, 14);
        etUser.setBackground(roundedBg(Color.argb(230, 12, 15, 24), Color.rgb(110, 95, 65), 10));
        LinearLayout.LayoutParams fieldLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        fieldLp.bottomMargin = dp(10);
        card.addView(etUser, fieldLp);

        etPass = new EditText(this);
        etPass.setHint("Senha");
        etPass.setText(prefs.getString("pass", ""));
        etPass.setHintTextColor(Color.GRAY);
        etPass.setTextColor(Color.WHITE);
        etPass.setSingleLine(true);
        etPass.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        etPass.setPadding(20, 14, 20, 14);
        etPass.setBackground(roundedBg(Color.argb(230, 12, 15, 24), Color.rgb(110, 95, 65), 10));
        LinearLayout.LayoutParams passLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        passLp.bottomMargin = dp(8);
        card.addView(etPass, passLp);

        cbRemember = new CheckBox(this);
        cbRemember.setText("Lembrar login e senha");
        cbRemember.setTextColor(Color.rgb(210, 220, 235));
        cbRemember.setTextSize(12);
        cbRemember.setChecked(prefs.getBoolean("remember", true));
        LinearLayout.LayoutParams cbLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        cbLp.bottomMargin = dp(10);
        card.addView(cbRemember, cbLp);

        btnLogin = new Button(this);
        btnLogin.setText("ENTRAR NO JOGO");
        btnLogin.setTextColor(Color.BLACK);
        btnLogin.setTypeface(Typeface.DEFAULT_BOLD);
        btnLogin.setBackground(roundedBg(Color.rgb(238, 185, 52), Color.rgb(255, 230, 140), 12));
        btnLogin.setOnClickListener(v -> doLogin());
        card.addView(btnLogin, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(44)));

        tvLoginStatus = new TextView(this);
        tvLoginStatus.setText("Conectado a 163.176.168.106:9958");
        tvLoginStatus.setTextColor(Color.rgb(165, 215, 255));
        tvLoginStatus.setTextSize(11);
        tvLoginStatus.setGravity(Gravity.CENTER);
        tvLoginStatus.setPadding(0, 10, 0, 0);
        card.addView(tvLoginStatus);

        centerWrap.addView(card, new LinearLayout.LayoutParams(dp(340), LinearLayout.LayoutParams.WRAP_CONTENT));
        loginScreen.addView(centerWrap, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
    }

    private void buildGameScreen() {
        gameScreen = new FrameLayout(this);

        gameView = new GameView(this, mapLoader);
        gameScreen.addView(gameView, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        // Top HUD bar
        LinearLayout topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setPadding(dp(10), dp(6), dp(10), dp(6));
        topBar.setBackgroundColor(Color.argb(195, 10, 14, 24));

        // Left hero + HP/MP bars
        LinearLayout vitalsCol = new LinearLayout(this);
        vitalsCol.setOrientation(LinearLayout.VERTICAL);

        tvHudHero = new TextView(this);
        tvHudHero.setTextColor(Color.rgb(255, 220, 110));
        tvHudHero.setTextSize(13);
        tvHudHero.setTypeface(Typeface.DEFAULT_BOLD);
        tvHudHero.setText("Hero Lv.1");
        vitalsCol.addView(tvHudHero);

        LinearLayout hpRow = new LinearLayout(this);
        hpRow.setOrientation(LinearLayout.HORIZONTAL);
        hpRow.setGravity(Gravity.CENTER_VERTICAL);
        pbHp = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        pbHp.setMax(100);
        pbHp.setProgress(100);
        pbHp.getProgressDrawable().setColorFilter(Color.rgb(225, 55, 55), android.graphics.PorterDuff.Mode.SRC_IN);
        hpRow.addView(pbHp, new LinearLayout.LayoutParams(dp(115), dp(10)));
        tvHpText = new TextView(this);
        tvHpText.setTextColor(Color.WHITE);
        tvHpText.setTextSize(10);
        tvHpText.setPadding(dp(6), 0, 0, 0);
        hpRow.addView(tvHpText);
        vitalsCol.addView(hpRow);

        LinearLayout mpRow = new LinearLayout(this);
        mpRow.setOrientation(LinearLayout.HORIZONTAL);
        mpRow.setGravity(Gravity.CENTER_VERTICAL);
        pbMp = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        pbMp.setMax(100);
        pbMp.setProgress(100);
        pbMp.getProgressDrawable().setColorFilter(Color.rgb(55, 145, 245), android.graphics.PorterDuff.Mode.SRC_IN);
        mpRow.addView(pbMp, new LinearLayout.LayoutParams(dp(115), dp(9)));
        tvMpText = new TextView(this);
        tvMpText.setTextColor(Color.rgb(185, 220, 255));
        tvMpText.setTextSize(10);
        tvMpText.setPadding(dp(6), 0, 0, 0);
        mpRow.addView(tvMpText);
        vitalsCol.addView(mpRow);

        topBar.addView(vitalsCol, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.3f));

        // Center map & wallet
        LinearLayout infoCol = new LinearLayout(this);
        infoCol.setOrientation(LinearLayout.VERTICAL);
        infoCol.setGravity(Gravity.END);
        infoCol.setPadding(0, 0, dp(10), 0);

        tvHudMap = new TextView(this);
        tvHudMap.setTextColor(Color.WHITE);
        tvHudMap.setTextSize(12);
        tvHudMap.setTypeface(Typeface.DEFAULT_BOLD);
        infoCol.addView(tvHudMap);

        tvHudWallet = new TextView(this);
        tvHudWallet.setTextColor(Color.rgb(245, 208, 92));
        tvHudWallet.setTextSize(11);
        infoCol.addView(tvHudWallet);

        topBar.addView(infoCol, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        Button btnLogout = new Button(this);
        btnLogout.setText("SAIR");
        btnLogout.setTextColor(Color.WHITE);
        btnLogout.setTextSize(11);
        btnLogout.setBackground(roundedBg(Color.rgb(165, 45, 45), Color.rgb(230, 90, 90), 10));
        btnLogout.setOnClickListener(v -> {
            client.disconnect();
            showLogin();
        });
        topBar.addView(btnLogout, new LinearLayout.LayoutParams(dp(58), dp(34)));

        gameScreen.addView(topBar, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP));

        // Right HUD controls (ATACAR, NPC, PULAR toggle)
        LinearLayout rightHud = new LinearLayout(this);
        rightHud.setOrientation(LinearLayout.VERTICAL);
        rightHud.setGravity(Gravity.END);
        rightHud.setPadding(0, 0, dp(12), dp(12));

        LinearLayout actionRow = new LinearLayout(this);
        actionRow.setOrientation(LinearLayout.HORIZONTAL);
        actionRow.setPadding(0, 0, 0, dp(8));

        Button btnNpc = new Button(this);
        btnNpc.setText("NPC");
        btnNpc.setTextColor(Color.BLACK);
        btnNpc.setTextSize(12);
        btnNpc.setTypeface(Typeface.DEFAULT_BOLD);
        btnNpc.setBackground(roundedBg(Color.rgb(255, 205, 65), Color.rgb(255, 240, 175), 14));
        btnNpc.setOnClickListener(v -> {
            ConquerClient.WorldEntity npc = client.findNearestNpc(17);
            if (npc != null) {
                client.sendNpcClick(npc.uid);
                gameView.addFloatingText(npc.x, npc.y, npc.name, Color.YELLOW);
            } else {
                Toast.makeText(this, "Nenhum NPC perto (chegue a <=17 tiles).", Toast.LENGTH_SHORT).show();
            }
        });
        LinearLayout.LayoutParams npcLp = new LinearLayout.LayoutParams(dp(64), dp(42));
        npcLp.rightMargin = dp(8);
        actionRow.addView(btnNpc, npcLp);

        Button btnAttack = new Button(this);
        btnAttack.setText("ATACAR");
        btnAttack.setTextColor(Color.WHITE);
        btnAttack.setTextSize(12);
        btnAttack.setTypeface(Typeface.DEFAULT_BOLD);
        btnAttack.setBackground(roundedBg(Color.rgb(205, 52, 46), Color.rgb(255, 130, 95), 14));
        btnAttack.setOnClickListener(v -> {
            ConquerClient.WorldEntity target = client.selectedTargetUid > 0
                    ? client.entities.get(client.selectedTargetUid)
                    : null;
            if (target == null) target = client.findNearestAttackable(16);
            if (target != null) {
                client.selectedTargetUid = target.uid;
                gameView.triggerAttackVisual();
                client.sendAttack(target, 0);
            } else {
                gameView.triggerAttackVisual();
                client.sendAttack(null, 0);
            }
        });
        actionRow.addView(btnAttack, new LinearLayout.LayoutParams(dp(84), dp(42)));
        rightHud.addView(actionRow);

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
        rightHud.addView(btnJump, new LinearLayout.LayoutParams(dp(156), dp(46)));

        FrameLayout.LayoutParams rightLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM | Gravity.END);
        gameScreen.addView(rightHud, rightLp);

        // Bottom-left Chat overlay + Native EditText
        LinearLayout chatBox = new LinearLayout(this);
        chatBox.setOrientation(LinearLayout.VERTICAL);
        chatBox.setPadding(dp(8), dp(6), dp(8), dp(6));
        chatBox.setBackground(roundedBg(Color.argb(175, 10, 14, 24), Color.argb(95, 212, 168, 67), 12));

        chatLogPanel = new LinearLayout(this);
        chatLogPanel.setOrientation(LinearLayout.VERTICAL);

        ScrollView chatScroll = new ScrollView(this);
        tvChatLog = new TextView(this);
        tvChatLog.setTextColor(Color.rgb(230, 238, 250));
        tvChatLog.setTextSize(11.5f);
        tvChatLog.setText("[Sistema] Bem-vindo ao Oblivion-CO Mobile 7032!");
        chatScroll.addView(tvChatLog);
        chatLogPanel.addView(chatScroll, new LinearLayout.LayoutParams(dp(285), dp(76)));
        chatBox.addView(chatLogPanel);

        LinearLayout chatInputRow = new LinearLayout(this);
        chatInputRow.setOrientation(LinearLayout.HORIZONTAL);
        chatInputRow.setPadding(0, dp(4), 0, 0);

        Button btnToggleChat = new Button(this);
        btnToggleChat.setText("-");
        btnToggleChat.setTextSize(12);
        btnToggleChat.setTextColor(Color.WHITE);
        btnToggleChat.setBackground(roundedBg(Color.rgb(42, 52, 74), Color.rgb(110, 130, 170), 8));
        btnToggleChat.setOnClickListener(v -> {
            chatExpanded = !chatExpanded;
            chatLogPanel.setVisibility(chatExpanded ? View.VISIBLE : View.GONE);
            btnToggleChat.setText(chatExpanded ? "-" : "+");
        });
        LinearLayout.LayoutParams togLp = new LinearLayout.LayoutParams(dp(34), dp(34));
        togLp.rightMargin = dp(4);
        chatInputRow.addView(btnToggleChat, togLp);

        etChat = new EditText(this);
        etChat.setHint("Digite no chat...");
        etChat.setHintTextColor(Color.LTGRAY);
        etChat.setTextColor(Color.WHITE);
        etChat.setTextSize(12.5f);
        etChat.setSingleLine(true);
        etChat.setImeOptions(EditorInfo.IME_ACTION_SEND);
        etChat.setPadding(12, 6, 12, 6);
        etChat.setBackground(roundedBg(Color.argb(225, 20, 26, 40), Color.rgb(90, 110, 150), 8));
        etChat.setOnEditorActionListener((v, actionId, event) -> {
            sendChatText();
            return true;
        });
        chatInputRow.addView(etChat, new LinearLayout.LayoutParams(0, dp(34), 1f));

        Button btnSend = new Button(this);
        btnSend.setText("ENVIAR");
        btnSend.setTextSize(10.5f);
        btnSend.setTextColor(Color.BLACK);
        btnSend.setTypeface(Typeface.DEFAULT_BOLD);
        btnSend.setBackground(roundedBg(Color.rgb(80, 205, 130), Color.rgb(160, 245, 190), 8));
        btnSend.setOnClickListener(v -> sendChatText());
        LinearLayout.LayoutParams sendLp = new LinearLayout.LayoutParams(dp(64), dp(34));
        sendLp.leftMargin = dp(4);
        chatInputRow.addView(btnSend, sendLp);

        chatBox.addView(chatInputRow, new LinearLayout.LayoutParams(dp(285), LinearLayout.LayoutParams.WRAP_CONTENT));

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
        SharedPreferences.Editor ed = getSharedPreferences(PREFS_NAME, MODE_PRIVATE).edit();
        boolean rem = cbRemember.isChecked();
        ed.putBoolean("remember", rem);
        if (rem) {
            ed.putString("user", u);
            ed.putString("pass", p);
        } else {
            ed.remove("user");
            ed.remove("pass");
        }
        ed.apply();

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
            if (currentNpcDialog != null && currentNpcDialog.isShowing()) {
                currentNpcDialog.dismiss();
            }
            gameScreen.setVisibility(View.GONE);
            loginScreen.setVisibility(View.VISIBLE);
            btnLogin.setEnabled(true);
        });
    }

    private void updateHud() {
        ConquerClient.HeroState h = client.hero;
        tvHudHero.setText((h.name.isEmpty() ? "Hero" : h.name) + "  Lv." + h.level);

        int maxHp = Math.max(1, h.maxHp);
        pbHp.setMax(maxHp);
        pbHp.setProgress(Math.max(0, Math.min(maxHp, h.hp)));
        tvHpText.setText("HP " + h.hp + "/" + maxHp);

        int maxMp = Math.max(1, h.maxMp);
        pbMp.setMax(maxMp);
        pbMp.setProgress(Math.max(0, Math.min(maxMp, h.mp)));
        tvMpText.setText("MP " + h.mp + "/" + maxMp);

        tvHudMap.setText(ConquerClient.mapName(h.mapId) + " (" + h.x + ", " + h.y + ")");
        tvHudWallet.setText("Gold: " + h.money + "  |  CPs: " + h.cps + "  |  Visiveis: " + client.entities.size());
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
    public void onCombatEvent(long attackerUid, long targetUid, int x, int y, int damage, boolean killed) {
        runOnUiThread(() -> {
            if (killed) {
                gameView.addFloatingText(x, y, "MORTE!", Color.rgb(255, 85, 85));
            } else if (damage > 0) {
                gameView.addFloatingText(x, y, "-" + damage,
                        attackerUid == client.hero.uid ? Color.rgb(255, 225, 70) : Color.rgb(255, 95, 95));
            }
        });
    }

    @Override
    public void onNpcDialog(ConquerClient.NpcDialog dialog) {
        runOnUiThread(() -> {
            if (currentNpcDialog != null && currentNpcDialog.isShowing()) {
                currentNpcDialog.dismiss();
            }
            LinearLayout panel = new LinearLayout(this);
            panel.setOrientation(LinearLayout.VERTICAL);
            panel.setPadding(dp(20), dp(16), dp(20), dp(14));
            panel.setBackground(roundedBg(Color.rgb(22, 26, 40), Color.rgb(212, 168, 67), 14));

            TextView title = new TextView(this);
            title.setText(dialog.npcName != null ? dialog.npcName : "NPC");
            title.setTextColor(Color.rgb(255, 212, 85));
            title.setTextSize(17);
            title.setTypeface(Typeface.DEFAULT_BOLD);
            title.setPadding(0, 0, 0, dp(8));
            panel.addView(title);

            if (dialog.text.length() > 0) {
                TextView body = new TextView(this);
                body.setText(dialog.text.toString());
                body.setTextColor(Color.rgb(235, 240, 250));
                body.setTextSize(14);
                body.setPadding(0, 0, 0, dp(12));
                panel.addView(body);
            }

            final EditText inputEt = dialog.hasInput ? new EditText(this) : null;
            if (inputEt != null) {
                inputEt.setHint("Digite aqui...");
                inputEt.setTextColor(Color.WHITE);
                inputEt.setHintTextColor(Color.GRAY);
                inputEt.setBackground(roundedBg(Color.rgb(14, 18, 30), Color.rgb(90, 110, 150), 8));
                inputEt.setPadding(16, 10, 16, 10);
                LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                ilp.bottomMargin = dp(10);
                panel.addView(inputEt, ilp);
            }

            if (dialog.options.isEmpty()) {
                dialog.options.add(new ConquerClient.NpcOption(255, "Fechar"));
            }

            for (ConquerClient.NpcOption opt : dialog.options) {
                Button b = new Button(this);
                b.setText(opt.text);
                b.setAllCaps(false);
                b.setTextSize(13.5f);
                boolean isClose = (opt.optionId == 255 && !dialog.isMessageBox);
                b.setTextColor(isClose ? Color.WHITE : Color.BLACK);
                b.setTypeface(Typeface.DEFAULT_BOLD);
                b.setBackground(isClose
                        ? roundedBg(Color.rgb(75, 82, 102), Color.rgb(130, 140, 165), 10)
                        : roundedBg(Color.rgb(238, 188, 55), Color.rgb(255, 228, 130), 10));
                LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, dp(40));
                blp.bottomMargin = dp(6);
                b.setOnClickListener(v -> {
                    if (currentNpcDialog != null) currentNpcDialog.dismiss();
                    if (!isClose) {
                        String inTxt = inputEt != null ? inputEt.getText().toString() : "";
                        int itype = dialog.isMessageBox ? 6 : (dialog.hasInput ? 3 : 2);
                        client.sendNpcOption(opt.optionId, itype, inTxt);
                    }
                });
                panel.addView(b, blp);
            }

            AlertDialog.Builder builder = new AlertDialog.Builder(this);
            builder.setView(panel);
            currentNpcDialog = builder.create();
            if (currentNpcDialog.getWindow() != null) {
                currentNpcDialog.getWindow().setBackgroundDrawableResource(android.R.color.transparent);
            }
            currentNpcDialog.show();
        });
    }

    @Override
    public void onChatMessage(String from, String text, int chatType) {
        runOnUiThread(() -> {
            chatLines.addLast("[" + from + "] " + text);
            while (chatLines.size() > 16) chatLines.removeFirst();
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
