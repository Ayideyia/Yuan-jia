package tv.yuanjia;

import android.app.Activity;
import android.app.Dialog;
import android.view.LayoutInflater;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.TextView;

final class ProxyDialog {
    private ProxyDialog() {
    }

    static void show(final Activity activity) {
        final Dialog dialog = new Dialog(activity, R.style.ProxyDialog);
        final View root = LayoutInflater.from(activity).inflate(R.layout.dialog_proxy, null);
        final EditText host = root.findViewById(R.id.proxy_host);
        final EditText port = root.findViewById(R.id.proxy_port);
        host.setText(DownloadProxy.host(activity));
        port.setText(DownloadProxy.port(activity));
        Focus.field(activity, host);
        Focus.field(activity, port);
        TextView cancel = root.findViewById(R.id.proxy_cancel);
        TextView save = root.findViewById(R.id.proxy_save);
        Focus.arm(cancel, 1.04f, Focus.paper(activity, cancel));
        Focus.arm(save, 1.04f, Focus.paper(activity, save));
        cancel.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                dialog.dismiss();
            }
        });
        save.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                DownloadProxy.save(activity, host.getText().toString(), port.getText().toString());
                dialog.dismiss();
            }
        });
        dialog.setContentView(root);
        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(Focus.round(activity.getColor(R.color.paper), Focus.dp(activity, 8)));
            window.setLayout(Focus.dp(activity, 420), WindowManager.LayoutParams.WRAP_CONTENT);
        }
        dialog.show();
        host.requestFocus();
    }
}
