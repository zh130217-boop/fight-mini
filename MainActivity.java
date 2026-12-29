package game;

import android.app.Activity;
import android.os.*;
import android.graphics.*;
import android.view.*;
import android.widget.*;
import android.media.*;
import android.net.wifi.WifiManager;
import java.io.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.*;

public class MainActivity extends Activity {
    static class P {
        float x = 100, y = 100, a, dx, dy;
        boolean fire, punch;
        int hp = 100, score, cool, pcool;
        String name = "Player";
        DataOutputStream out;
    }
    final ConcurrentHashMap<Integer, P> players = new ConcurrentHashMap<>();
    final ArrayList<float[]> bullets = new ArrayList<>();
    volatile String state = "|", info = "";
    volatile boolean running = true, mf, mp;
    volatile float mdx, mdy;
    volatile int myId = 0, lastHp = 100;
    ServerSocket server;
    Socket client;
    Game view;
    ToneGenerator tone;
    Random rnd = new Random();

    public void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        tone = new ToneGenerator(AudioManager.STREAM_MUSIC, 60);
        LinearLayout menu = new LinearLayout(this);
        menu.setOrientation(LinearLayout.VERTICAL);
        menu.setPadding(80, 30, 80, 30);
        final EditText name = new EditText(this);
        name.setHint("আপনার নাম");
        name.setSingleLine();
        Button host = new Button(this);
        host.setText("হোস্ট করুন");
        final EditText ip = new EditText(this);
        ip.setHint("হোস্টের IP");
        ip.setSingleLine();
        WifiManager wm = (WifiManager) getApplicationContext().getSystemService(WIFI_SERVICE);
        int g = wm.getDhcpInfo().gateway;
        if (g != 0) ip.setText((g & 255) + "." + (g >> 8 & 255) + "." + (g >> 16 & 255) + "." + (g >> 24 & 255));
        Button join = new Button(this);
        join.setText("যোগ দিন");
        menu.addView(name);
        menu.addView(host);
        menu.addView(ip);
        menu.addView(join);
        ScrollView sv = new ScrollView(this);
        sv.addView(menu);
        setContentView(sv);
        host.setOnClickListener(v -> start(true, clean(name.getText().toString()), ""));
        join.setOnClickListener(v -> start(false, clean(name.getText().toString()), ip.getText().toString().trim()));
    }

    String clean(String s) {
        s = s.replaceAll("[,;|]", "").trim();
        if (s.isEmpty()) return "Player";
        return s.length() > 10 ? s.substring(0, 10) : s;
    }

    void start(boolean isHost, String name, String ip) {
        view = new Game();
        setContentView(view);
        if (isHost) {
            P me = new P();
            me.name = name;
            players.put(0, me);
            new Thread(this::hostLoop).start();
            new Thread(this::accept).start();
        } else new Thread(() -> join(name, ip)).start();
    }

    String myIps() {
        String s = "";
        try {
            for (NetworkInterface n : Collections.list(NetworkInterface.getNetworkInterfaces()))
                for (InetAddress a : Collections.list(n.getInetAddresses()))
                    if (a instanceof Inet4Address && a.isSiteLocalAddress()) s += a.getHostAddress() + "  ";
        } catch (Exception e) {}
        return s;
    }

    void accept() {
        try {
            server = new ServerSocket(5555);
            int next = 1;
            while (running) {
                Socket s = server.accept();
                final int id = next++;
                new Thread(() -> serve(s, id)).start();
            }
        } catch (Exception e) {}
    }

    void serve(Socket s, int id) {
        try {
            s.setTcpNoDelay(true);
            DataInputStream in = new DataInputStream(s.getInputStream());
            DataOutputStream out = new DataOutputStream(s.getOutputStream());
            P p = new P();
            p.name = in.readUTF();
            if (players.size() >= 8) { s.close(); return; }
            out.writeUTF("" + id);
            p.out = out;
            spawn(p);
            players.put(id, p);
            while (running) {
                String[] m = in.readUTF().split(",");
                p.dx = Float.parseFloat(m[0]);
                p.dy = Float.parseFloat(m[1]);
                p.fire = m[2].equals("1");
                p.punch = m[3].equals("1");
            }
        } catch (Exception e) {}
        players.remove(id);
        try { s.close(); } catch (Exception e) {}
    }

    void spawn(P p) {
        p.x = 100 + rnd.nextInt(1400);
        p.y = 100 + rnd.nextInt(700);
        p.hp = 100;
    }

    void hit(P p, int dmg, P by) {
        p.hp -= dmg;
        if (p.hp <= 0) { by.score++; spawn(p); }
    }

    void hostLoop() {
        while (running) {
            P me = players.get(0);
            me.dx = mdx; me.dy = mdy; me.fire = mf; me.punch = mp;
            for (Map.Entry<Integer, P> e : players.entrySet()) {
                P p = e.getValue();
                if (p.dx != 0 || p.dy != 0) p.a = (float) Math.atan2(p.dy, p.dx);
                p.x = Math.max(30, Math.min(1570, p.x + p.dx * 11));
                p.y = Math.max(30, Math.min(870, p.y + p.dy * 11));
                if (p.cool > 0) p.cool--;
                if (p.pcool > 0) p.pcool--;
                P near = null;
                float best = 650;
                for (P o : players.values()) {
                    float d = (float) Math.hypot(o.x - p.x, o.y - p.y);
                    if (o != p && d < best) { best = d; near = o; }
                }
                if ((p.fire || p.punch) && near != null) p.a = (float) Math.atan2(near.y - p.y, near.x - p.x);
                if (p.fire && p.cool == 0) {
                    p.cool = 8;
                    float c = (float) Math.cos(p.a), s = (float) Math.sin(p.a);
                    bullets.add(new float[]{p.x + c * 40, p.y + s * 40, c * 30, s * 30, e.getKey(), 30});
                }
                if (p.punch && p.pcool == 0) {
                    p.pcool = 15;
                    if (near != null && best < 100) hit(near, 25, p);
                }
            }
            for (Iterator<float[]> it = bullets.iterator(); it.hasNext(); ) {
                float[] b = it.next();
                b[0] += b[2]; b[1] += b[3]; b[5]--;
                boolean dead = b[5] <= 0;
                P owner = players.get((int) b[4]);
                for (Map.Entry<Integer, P> e : players.entrySet()) {
                    P p = e.getValue();
                    if (!dead && owner != null && e.getKey() != (int) b[4] && Math.hypot(p.x - b[0], p.y - b[1]) < 34) {
                        hit(p, 10, owner);
                        dead = true;
                    }
                }
                if (dead) it.remove();
            }
            StringBuilder sb = new StringBuilder();
            for (Map.Entry<Integer, P> e : players.entrySet()) {
                P p = e.getValue();
                sb.append(e.getKey()).append(',').append((int) p.x).append(',').append((int) p.y).append(',')
                  .append(p.a).append(',').append(p.hp).append(',').append(p.score).append(',')
                  .append(p.pcool > 9 ? 1 : 0).append(',').append(p.name).append(';');
            }
            sb.append('|');
            for (float[] b : bullets) sb.append((int) b[0]).append(',').append((int) b[1]).append(';');
            state = sb.toString();
            for (P p : players.values())
                if (p.out != null) try { p.out.writeUTF(state); } catch (Exception ex) {}
            info = "আপনার IP: " + myIps();
            view.postInvalidate();
            SystemClock.sleep(33);
        }
    }

    void join(String name, String ip) {
        try {
            client = new Socket();
            client.connect(new InetSocketAddress(ip, 5555), 4000);
            client.setTcpNoDelay(true);
            DataInputStream in = new DataInputStream(client.getInputStream());
            DataOutputStream out = new DataOutputStream(client.getOutputStream());
            out.writeUTF(name);
            myId = Integer.parseInt(in.readUTF());
            new Thread(() -> {
                try {
                    while (running) {
                        out.writeUTF(mdx + "," + mdy + "," + (mf ? 1 : 0) + "," + (mp ? 1 : 0));
                        SystemClock.sleep(33);
                    }
                } catch (Exception e) {}
            }).start();
            while (running) {
                state = in.readUTF();
                view.postInvalidate();
            }
        } catch (Exception e) {
            if (running) runOnUiThread(() -> {
                Toast.makeText(this, "সংযোগ হয়নি বা কেটে গেছে", Toast.LENGTH_LONG).show();
                recreate();
            });
        }
    }

    public void onDestroy() {
        super.onDestroy();
        running = false;
        try { if (server != null) server.close(); } catch (Exception e) {}
        try { if (client != null) client.close(); } catch (Exception e) {}
    }

    class Game extends View {
        Paint q = new Paint(Paint.ANTI_ALIAS_FLAG);
        float bx, by;
        int stick = -1, shots;

        Game() { super(MainActivity.this); }

        void circle(Canvas c, float x, float y, float r, int color) {
            q.setColor(color);
            c.drawCircle(x, y, r, q);
        }

        protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight(), k = Math.min(w / 1600, h / 900);
            c.drawColor(Color.BLACK);
            c.save();
            c.translate((w - 1600 * k) / 2, (h - 900 * k) / 2);
            c.scale(k, k);
            q.setColor(0xFF2E4A34);
            c.drawRect(0, 0, 1600, 900, q);
            q.setTextSize(28);
            q.setTextAlign(Paint.Align.CENTER);
            String[] parts = state.split("\\|", -1);
            for (String s : parts[0].split(";")) {
                String[] m = s.split(",");
                if (m.length < 8) continue;
                int id = Integer.parseInt(m[0]), hp = Integer.parseInt(m[4]);
                float x = Float.parseFloat(m[1]), y = Float.parseFloat(m[2]), a = Float.parseFloat(m[3]);
                float co = (float) Math.cos(a), si = (float) Math.sin(a);
                int body = Color.HSVToColor(new float[]{id * 67 % 360, 0.8f, 1});
                q.setStrokeWidth(12);
                q.setColor(Color.BLACK);
                c.drawLine(x, y, x + co * 52, y + si * 52, q);
                circle(c, x, y, 30, body);
                circle(c, x + co * 8, y + si * 8, 17, 0xFFFFCC99);
                float reach = m[6].equals("1") ? 75 : 30;
                circle(c, x + co * reach - si * 20, y + si * reach + co * 20, 11, 0xFFFFCC99);
                q.setColor(Color.RED);
                c.drawRect(x - 35, y - 50, x + 35, y - 42, q);
                q.setColor(Color.GREEN);
                c.drawRect(x - 35, y - 50, x - 35 + hp * 0.7f, y - 42, q);
                q.setColor(Color.WHITE);
                c.drawText((id == myId ? "▶ " : "") + m[7] + "  " + m[5], x, y - 58, q);
                if (id == myId) {
                    if (hp < lastHp) tone.startTone(ToneGenerator.TONE_PROP_BEEP, 60);
                    lastHp = hp;
                }
            }
            int n = 0;
            if (parts.length > 1)
                for (String s : parts[1].split(";")) {
                    String[] m = s.split(",");
                    if (m.length < 2) continue;
                    circle(c, Float.parseFloat(m[0]), Float.parseFloat(m[1]), 7, Color.YELLOW);
                    n++;
                }
            if (n > shots) tone.startTone(ToneGenerator.TONE_CDMA_PIP, 30);
            shots = n;
            c.restore();
            if (stick >= 0) circle(c, bx, by, h * 0.14f, 0x44FFFFFF);
            circle(c, w * 0.88f, h * 0.70f, h * 0.12f, 0xAAFF3D00);
            circle(c, w * 0.72f, h * 0.84f, h * 0.11f, 0xAA2979FF);
            q.setColor(Color.WHITE);
            q.setTextSize(h * 0.05f);
            c.drawText("FIRE", w * 0.88f, h * 0.72f, q);
            c.drawText("PUNCH", w * 0.72f, h * 0.86f, q);
            c.drawText(info, w / 2, h * 0.07f, q);
        }

        public boolean onTouchEvent(MotionEvent e) {
            float w = getWidth(), h = getHeight(), dx = 0, dy = 0;
            int act = e.getActionMasked();
            boolean f = false, p = false, moving = false;
            for (int i = 0; i < e.getPointerCount(); i++) {
                if (act == MotionEvent.ACTION_UP || act == MotionEvent.ACTION_CANCEL
                        || act == MotionEvent.ACTION_POINTER_UP && i == e.getActionIndex()) continue;
                float x = e.getX(i), y = e.getY(i);
                int id = e.getPointerId(i);
                if (x < w / 2) {
                    if (stick != id) { stick = id; bx = x; by = y; }
                    float r = h * 0.14f;
                    dx = (x - bx) / r;
                    dy = (y - by) / r;
                    float len = (float) Math.hypot(dx, dy);
                    if (len > 1) { dx /= len; dy /= len; }
                    moving = true;
                } else if (Math.hypot(x - w * 0.88f, y - h * 0.70f) < h * 0.14f) f = true;
                else if (Math.hypot(x - w * 0.72f, y - h * 0.84f) < h * 0.13f) p = true;
            }
            if (!moving) stick = -1;
            mdx = dx; mdy = dy; mf = f; mp = p;
            invalidate();
            return true;
        }
    }
}
