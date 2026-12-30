package com.flaggedlife.tournamentscores;

import android.app.Activity;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.graphics.Color;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.WindowManager;
import android.widget.*;
import org.json.JSONObject;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;

/** Native, game-scoped coach view. The referee is the only game authority. */
public final class LiveCoachActivity extends Activity {
    private static final int GOLD=0xffffd329, BG=0xff0c0e12, PANEL=0xff1b2027, MUTED=0xffbec4cb;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private EditText address;
    private TextView connection, assignment, period, gameClock, secondary, down, requestStatus;
    private TextView homeName, awayName, homeScore, awayScore, homeDetails, awayDetails;
    private ImageView homeLogo, awayLogo;
    private Button connect, timeout;
    private String base, homeKey="", awayKey="";
    private boolean foreground, inFlight, canRequest, sending;
    private int generation;
    private final Runnable poll = this::pollNow;

    @Override public void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        getWindow().setStatusBarColor(BG); getWindow().setNavigationBarColor(BG);
        ScrollView scroll=new ScrollView(this); scroll.setFillViewport(true); scroll.setBackgroundColor(BG);
        LinearLayout root=column(); root.setPadding(dp(14),dp(12),dp(14),dp(16)); scroll.addView(root);
        root.addView(label("GAME TIME  /  COACH",22,GOLD,true));
        root.addView(label("Connect to your team's referee link",15,MUTED,false));
        address=new EditText(this); address.setSingleLine(); address.setHint("Paste your private connection link"); address.setTextColor(Color.WHITE);
        address.setHintTextColor(MUTED); address.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_URI);
        root.addView(address); connect=new Button(this); connect.setText("CONNECT"); root.addView(connect);
        connect.setOnClickListener(v-> { if(base!=null) disconnect(); else connect(); });
        connection=label("Not connected",14,MUTED,true); root.addView(connection);
        assignment=label("YOUR TEAM —",19,GOLD,true); root.addView(assignment);
        period=label("PREGAME",16,GOLD,true); root.addView(period);
        gameClock=label("--:--",64,Color.WHITE,true); root.addView(gameClock);
        secondary=label("",22,GOLD,true); root.addView(secondary);
        down=label("DOWN —",18,Color.WHITE,true); root.addView(down);
        LinearLayout row=new LinearLayout(this); row.setOrientation(LinearLayout.HORIZONTAL); root.addView(row);
        LinearLayout a=column(), z=column(); a.setPadding(dp(6),dp(8),dp(6),dp(8)); z.setPadding(dp(6),dp(8),dp(6),dp(8));
        a.setBackgroundColor(PANEL); z.setBackgroundColor(PANEL);
        LinearLayout.LayoutParams ap=new LinearLayout.LayoutParams(0,-2,1); ap.setMargins(0,0,dp(4),0); row.addView(a,ap);
        LinearLayout.LayoutParams zp=new LinearLayout.LayoutParams(0,-2,1); zp.setMargins(dp(4),0,0,0); row.addView(z,zp);
        homeLogo=logo(a); awayLogo=logo(z);
        homeName=label("HOME",17,Color.WHITE,true); awayName=label("AWAY",17,Color.WHITE,true); a.addView(homeName); z.addView(awayName);
        homeScore=label("—",48,Color.WHITE,true); awayScore=label("—",48,Color.WHITE,true); a.addView(homeScore); z.addView(awayScore);
        homeDetails=label("",14,MUTED,false); awayDetails=label("",14,MUTED,false); a.addView(homeDetails); z.addView(awayDetails);
        timeout=new Button(this); timeout.setText("REQUEST TIMEOUT"); timeout.setTextColor(Color.BLACK);
        timeout.setBackgroundTintList(android.content.res.ColorStateList.valueOf(GOLD)); timeout.setEnabled(false); root.addView(timeout,new LinearLayout.LayoutParams(-1,dp(60)));
        timeout.setOnClickListener(v->requestTimeout());
        requestStatus=label("Only the referee can approve a timeout.",15,MUTED,false); root.addView(requestStatus);
        Button back=new Button(this); back.setText("BACK TO COACH APP"); back.setOnClickListener(v->finish()); root.addView(back);
        setContentView(scroll);
    }

    private int dp(int n){return Math.round(n*getResources().getDisplayMetrics().density);}
    private LinearLayout column(){LinearLayout l=new LinearLayout(this);l.setOrientation(LinearLayout.VERTICAL);return l;}
    private TextView label(String s,int size,int color,boolean bold){TextView t=new TextView(this);t.setText(s);t.setTextSize(size);t.setTextColor(color);t.setGravity(Gravity.CENTER);t.setPadding(0,dp(4),0,dp(4));if(bold)t.setTypeface(Typeface.DEFAULT,Typeface.BOLD);return t;}
    private ImageView logo(LinearLayout parent){ImageView v=new ImageView(this); v.setScaleType(ImageView.ScaleType.FIT_CENTER);parent.addView(v,new LinearLayout.LayoutParams(-1,dp(64)));v.setVisibility(android.view.View.GONE);return v;}

    // No arbitrary URL, DNS lookup, redirect, credentials, query or public internet address.
    static String validatedLink(String raw) throws Exception {
        URI u=new URI(raw.trim()); String host=u.getHost();
        if(!"http".equals(u.getScheme()) || host==null || !host.matches("[0-9]{1,3}(\\.[0-9]{1,3}){3}") ||
            u.getPort()<1 || u.getPort()>65535 || u.getRawUserInfo()!=null || u.getRawQuery()!=null ||
            u.getRawFragment()!=null || !u.getRawPath().matches("/coach/[a-f0-9]{32}/?")) throw new IOException("Invalid coach link");
        String[] octets=host.split("\\."); int[] ip=new int[4];
        for(int i=0;i<4;i++){ip[i]=Integer.parseInt(octets[i]);if(ip[i]>255||!Integer.toString(ip[i]).equals(octets[i]))throw new IOException("Invalid address");}
        if(!(ip[0]==10 || ip[0]==192&&ip[1]==168 || ip[0]==172&&ip[1]>=16&&ip[1]<=31))throw new IOException("Use a private Wi-Fi network");
        return "http://"+host+":"+u.getPort()+u.getRawPath().replaceFirst("/$","");
    }
    private void connect(){
        try{base=validatedLink(address.getText().toString());}catch(Exception e){connection.setText(e.getMessage());return;}
        generation++; address.setText("");address.setEnabled(false);connect.setText("DISCONNECT");connection.setText("Connecting…");
        ((android.view.inputmethod.InputMethodManager)getSystemService(INPUT_METHOD_SERVICE)).hideSoftInputFromWindow(address.getWindowToken(),0);
        main.removeCallbacks(poll);pollNow();
    }
    private void disconnect(){
        base=null;generation++;inFlight=false;sending=false;main.removeCallbacks(poll);canRequest=false;timeout.setEnabled(false);
        address.setEnabled(true);connect.setText("CONNECT");connection.setText("Disconnected");assignment.setText("YOUR TEAM —");
        homeLogo.setImageDrawable(null);awayLogo.setImageDrawable(null);homeLogo.setVisibility(android.view.View.GONE);awayLogo.setVisibility(android.view.View.GONE);homeKey=awayKey="";
        period.setText("—");gameClock.setText("--:--");secondary.setText("");down.setText("DOWN —");homeName.setText("HOME");awayName.setText("AWAY");homeScore.setText("—");awayScore.setText("—");homeDetails.setText("");awayDetails.setText("");requestStatus.setText("Only the referee can approve a timeout.");
    }
    private byte[] read(String url,boolean post,int limit)throws Exception{
        HttpURLConnection c=(HttpURLConnection)new URL(url).openConnection(Proxy.NO_PROXY);
        c.setInstanceFollowRedirects(false);c.setConnectTimeout(1500);c.setReadTimeout(1500);c.setUseCaches(false);
        if(post){c.setRequestMethod("POST");c.setDoOutput(true);c.setFixedLengthStreamingMode(0);try(OutputStream out=c.getOutputStream()){}}
        try{if(c.getResponseCode()!=200)throw new IOException("Connection unavailable");try(InputStream in=c.getInputStream();ByteArrayOutputStream out=new ByteArrayOutputStream()){byte[] b=new byte[4096];int n;while((n=in.read(b))!=-1){if(out.size()+n>limit)throw new IOException("Response too large");out.write(b,0,n);}return out.toByteArray();}}finally{c.disconnect();}
    }
    private Bitmap fetchLogo(String url,String side,String key)throws Exception{
        if(!key.matches("[a-f0-9]{32}"))return null;
        byte[] b=read(url+"/logo/"+side+"/"+key,false,524288);
        BitmapFactory.Options o=new BitmapFactory.Options();o.inJustDecodeBounds=true;BitmapFactory.decodeByteArray(b,0,b.length,o);
        if(o.outWidth<1||o.outHeight<1||o.outWidth>512||o.outHeight>512)return null;
        return BitmapFactory.decodeByteArray(b,0,b.length);
    }
    private void pollNow(){
        if(!foreground||base==null||inFlight||sending)return;
        final String url=base, hk=homeKey, ak=awayKey; final int gen=generation;
        inFlight=true;io.execute(()->{
            try{
                JSONObject data=new JSONObject(new String(read(url+"/state",false,65536),StandardCharsets.UTF_8));
                JSONObject board=data.getJSONObject("scoreboard");
                String newH=board.isNull("homeArtworkKey")?"":board.optString("homeArtworkKey");
                String newA=board.isNull("awayArtworkKey")?"":board.optString("awayArtworkKey");
                Bitmap h=null,a=null;
                if(!newH.equals(hk))try{h=fetchLogo(url,"a",newH);}catch(Exception ignored){}
                if(!newA.equals(ak))try{a=fetchLogo(url,"b",newA);}catch(Exception ignored){}
                final Bitmap bh=h,ba=a;main.post(()->{if(gen!=generation)return;inFlight=false;if(!foreground)return;render(data,board,newH,newA,bh,ba);schedule();});
            }catch(Exception e){main.post(()->{if(gen!=generation)return;inFlight=false;if(!foreground)return;connection.setText("CONNECTION LOST — SCOREBOARD FROZEN");canRequest=false;timeout.setEnabled(false);schedule();});}
        });
    }
    private void schedule(){main.removeCallbacks(poll);if(foreground&&base!=null)main.postDelayed(poll,350);}
    private void art(ImageView v,String key,Bitmap b){v.setImageBitmap(b);v.setVisibility(b==null?android.view.View.GONE:android.view.View.VISIBLE);}
    private String details(JSONObject board,String prefix,String side){
        String s=(side.equals(board.optString("possession"))?"POSSESSION  •  ":"")+"Timeouts "+board.optInt(prefix+"Timeouts");
        if(!board.isNull(prefix+"Blitzes"))s+="\nBlitzes "+board.optInt(prefix+"Blitzes");return s;
    }
    private void render(JSONObject d,JSONObject b,String hk,String ak,Bitmap h,Bitmap a){
        boolean home="A".equals(d.optString("team")); connection.setText(b.optBoolean("final")?"FINAL SCORE":"LIVE • REFEREE CONNECTED");
        assignment.setText("YOUR TEAM: "+b.optString(home?"home":"away"));
        homeName.setText(b.optString("home"));awayName.setText(b.optString("away"));
        homeScore.setText(""+b.optInt("homeScore"));awayScore.setText(""+b.optInt("awayScore"));
        homeDetails.setText(details(b,"home","A"));awayDetails.setText(details(b,"away","B"));
        if(!hk.equals(homeKey)){art(homeLogo,hk,h);homeKey=h==null&&!hk.isEmpty()?"":hk;}
        if(!ak.equals(awayKey)){art(awayLogo,ak,a);awayKey=a==null&&!ak.isEmpty()?"":ak;}
        period.setText(b.optString("period"));gameClock.setText(b.optString("gameClock"));
        secondary.setText(b.optBoolean("showSecondaryClock")?b.optString("secondaryLabel")+"  "+b.optString("secondaryClock"):"");
        down.setText(b.optBoolean("final")?"FINAL":"DOWN "+b.optInt("down"));
        canRequest=d.optBoolean("canRequest")&&!b.optBoolean("final");
        String state=d.optString("requestStatus");
        timeout.setEnabled(!sending && canRequest && !"PENDING".equals(state));
        switch(state){case "PENDING":requestStatus.setText("REQUEST SENT — awaiting referee");break;case "APPROVED":requestStatus.setText("TIMEOUT APPROVED");break;case "DECLINED":requestStatus.setText("Request declined");break;case "EXPIRED":requestStatus.setText("Request expired — ask referee again");break;case "UNAVAILABLE":requestStatus.setText("Timeout unavailable");break;default:requestStatus.setText("Only the referee can approve a timeout.");}
    }
    private void requestTimeout(){
        if(!foreground||base==null||!canRequest||sending)return;
        final String url=base,id=UUID.randomUUID().toString(); final int gen=generation;
        sending=true;canRequest=false;timeout.setEnabled(false);requestStatus.setText("Sending request…");main.removeCallbacks(poll);
        // Queue behind at most one scoreboard request. Never automatically repeat a POST.
        io.execute(()->{try{String status=new String(read(url+"/timeout/"+id,true,128),StandardCharsets.UTF_8);
            main.post(()->{if(gen!=generation)return;sending=false;requestStatus.setText("PENDING".equals(status)?"REQUEST SENT — awaiting referee":status.replace('_',' '));schedule();});
        }catch(Exception e){main.post(()->{if(gen!=generation)return;sending=false;requestStatus.setText("Request not confirmed — checking referee");schedule();});}});
    }
    @Override protected void onResume(){super.onResume();foreground=true;pollNow();}
    @Override protected void onPause(){foreground=false;main.removeCallbacks(poll);canRequest=false;timeout.setEnabled(false);super.onPause();}
    @Override protected void onDestroy(){generation++;main.removeCallbacksAndMessages(null);io.shutdownNow();super.onDestroy();}
}

