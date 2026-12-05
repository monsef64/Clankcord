package fi.gtrxac.discord;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Bundle;
import android.util.Log;
import android.view.View;
import android.view.Window;
import android.widget.ImageView;
import android.widget.TextView;

import javax.microedition.io.SocketConnection;

import cc.nnproject.json.JSON;
import cc.nnproject.json.JSONObject;
import fi.gtrxac.bluewap.http.HTTP;
import tech.alicesworld.ModernConnector.ModernConnector;
import tech.alicesworld.ModernConnector.WebSocketClient;

/**
 * Logs in by QR code. The user scans the code with the Discord mobile app
 * and approves the login; the token is then received over the gateway.
 *
 * This uses the same connection modes as the gateway: the QR login protocol
 * is relayed by a gateway proxy (proxy connection mode), or connected to
 * directly (direct connection mode, where the proxy URL is Discord's remote
 * auth gateway).
 */
public class QrLoginActivity extends Activity {
    private static final String TAG = "QrLogin";

    private volatile boolean running;
    private boolean gotToken;

    private ImageView qrImage;
    private TextView statusText;

    private SocketConnection sc;
    private WebSocketClient ws;

    public void onCreate(Bundle savedInstanceState) {
        Theme.load(this);
        super.onCreate(savedInstanceState);
        this.requestWindowFeature(Window.FEATURE_PROGRESS);
        setContentView(R.layout.activity_qr_login);

        qrImage = (ImageView) findViewById(R.id.qrImage);
        statusText = (TextView) findViewById(R.id.qrStatus);

        Account account = App.pendingAccount;

        if (account == null) {
            showError(getString(R.string.qr_login_no_pending_account));
            return;
        }

        if (!account.useProxy) {
            showError(getString(R.string.qr_login_direct_unsupported));
            return;
        }

        if (account.gatewayUrl == null || account.gatewayUrl.length() == 0) {
            showError(getString(R.string.qr_login_no_gateway_url));
            return;
        }

        running = true;

        new Thread() {
            @Override
            public void run() {
                runQrLogin();
            }
        }.start();
    }

    private void runQrLogin() {
        Account account = App.pendingAccount;

        java.io.InputStream is = null;
        java.io.OutputStream os = null;

        try {
            String url = account.gatewayUrl;

            if (!url.startsWith("socket://") && !url.startsWith("ws://") &&
                !url.startsWith("wss://")) {
                url = "socket://" + url; // assume proxied gateway
            }

            Log.i(TAG, "Connecting to gateway for QR login: " + url);
            setStatus(R.string.qr_login_connecting);

            Object conn = ModernConnector.open(url);

            if (conn instanceof WebSocketClient) {
                Log.d(TAG, "QR login using WebSocket transport");
                ws = (WebSocketClient) conn;
            }
            else {
                Log.d(TAG, "QR login using raw socket transport");
                sc = (SocketConnection) conn;
                sc.setSocketOption(SocketConnection.KEEPALIVE, 1);
                is = sc.openInputStream();
                os = sc.openOutputStream();
            }

            StringBuffer sb = new StringBuffer();
            String msgStr;

            while (running) {
                if (ws != null) {
                    msgStr = ws.receiveMessageString();
                    if (msgStr == null) continue;
                }
                else {
                    // Newline-delimited JSON messages
                    while (true) {
                        int ch = is.read();
                        if (ch == '\n' || ch == -1) {
                            if (sb.length() > 0) {
                                msgStr = new String(sb.toString().getBytes("ISO-8859-1"),
                                    "UTF-8");
                                sb = new StringBuffer();
                                break;
                            }
                            if (ch == -1) return;
                        }
                        else {
                            sb.append((char) ch);
                        }
                    }
                }

                JSONObject message = JSON.getObject(msgStr);
                String op = message.getString("t", "");

                Log.d(TAG, "QR login event: " + op);

                if (op.equals("GATEWAY_HELLO")) {
                    JSONObject msg = new JSONObject();
                    msg.put("op", -1);
                    msg.put("t", "GATEWAY_CONNECT_REMOTEAUTH");
                    send(os, msg);
                }
                else if (op.equals("qrlogin_code")) {
                    String fingerprint = message.getString("d");
                    showQrImage(account.apiUrl + "/api/v9/qr/" + fingerprint);
                }
                else if (op.equals("qrlogin_token")) {
                    gotToken = true;
                    String token = message.getString("d");
                    finishLogin(token);
                    return;
                }
                else {
                    // Disconnect or unknown event
                    Log.w(TAG, "QR login connection closed by server");
                    closeConnection();

                    if (!gotToken) {
                        showError(getString(R.string.qr_login_disconnected));
                    }
                    return;
                }
            }
        }
        catch (Exception e) {
            Log.e(TAG, "QR login failed", e);
            closeConnection();

            if (!gotToken) {
                showError(getString(R.string.qr_login_disconnected));
            }
        }
        finally {
            try { is.close(); } catch (Exception e) {}
            try { os.close(); } catch (Exception e) {}
        }
    }

    private void send(java.io.OutputStream os, JSONObject msg) throws Exception {
        String data = msg.build() + "\n";

        if (ws != null) {
            ws.sendMessage(msg.build());
        }
        else {
            os.write(data.getBytes("UTF-8"));
            os.flush();
        }
    }

    private void closeConnection() {
        running = false;
        if (ws != null) {
            try { ws.close(); } catch (Exception e) {}
        }
        if (sc != null) {
            try { sc.close(); } catch (Exception e) {}
        }
    }

    /**
     * Download the QR code image (served by the API proxy) and show it.
     */
    private void showQrImage(final String url) {
        Log.d(TAG, "Fetching QR image from " + url);
        setStatus(R.string.qr_login_retrieving);

        try {
            HTTP http = HTTP.createRequest("GET", url);

            int responseCode = http.getResponseCode();
            if (responseCode < 200 || responseCode >= 300) {
                throw new Exception("HTTP " + responseCode);
            }

            byte[] imageData = http.getResponseBytes();
            http.close();

            Bitmap bitmap = BitmapFactory.decodeByteArray(imageData, 0, imageData.length);
            if (bitmap == null) throw new Exception("Invalid image data");

            final Bitmap qrBitmap = bitmap;

            runOnUiThread(new Runnable() {
                public void run() {
                    if (isFinishing()) return;
                    qrImage.setImageBitmap(qrBitmap);
                    qrImage.setVisibility(View.VISIBLE);
                    setStatus(R.string.qr_login_scan);
                }
            });
        }
        catch (Exception e) {
            Log.e(TAG, "Failed to load QR image", e);
            showError(getString(R.string.qr_login_image_failed));
        }
    }

    /**
     * Log in with the received token, using the same completion flow as
     * password/token login.
     */
    private void finishLogin(String token) {
        Log.i(TAG, "QR login succeeded");
        closeConnection();

        runOnUiThread(new Runnable() {
            public void run() {
                if (isFinishing()) return;
                qrImage.setVisibility(View.VISIBLE);
                setStatus(R.string.qr_login_success);
            }
        });

        LoginActivity.completeLogin(this, null, token);
    }

    private void setStatus(final int resId) {
        runOnUiThread(new Runnable() {
            public void run() {
                if (isFinishing()) return;
                statusText.setText(resId);
            }
        });
    }

    private void showError(final String message) {
        runOnUiThread(new Runnable() {
            public void run() {
                if (isFinishing()) return;

                new AlertDialog.Builder(QrLoginActivity.this)
                    .setTitle(R.string.qr_login_failed)
                    .setMessage(message)
                    .setPositiveButton(R.string.action_close,
                        new DialogInterface.OnClickListener() {
                            public void onClick(DialogInterface dialog, int which) {
                                finish();
                            }
                        })
                    .show();
            }
        });
    }

    public void onDestroy() {
        closeConnection();
        super.onDestroy();
    }

    public void onBackPressed() {
        closeConnection();
        finish();
    }
}
