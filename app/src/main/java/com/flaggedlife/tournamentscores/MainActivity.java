package com.flaggedlife.tournamentscores;

import android.app.*;
import android.content.*;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.Outline;
import android.graphics.BitmapFactory;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.provider.Settings;
import android.net.Uri;
import android.os.*;
import android.text.InputType;
import android.view.*;
import android.webkit.*;
import android.widget.*;
import android.text.method.PasswordTransformationMethod;
import android.text.method.HideReturnsTransformationMethod;
import androidx.core.content.FileProvider;
import org.json.*;
import java.io.*;
import java.net.URI;
import javax.net.ssl.HttpsURLConnection;
import java.text.DateFormat;
import java.util.*;
import java.util.concurrent.*;

public final class MainActivity extends Activity {
    private static final int BG=0xfff8f6ef, INK=0xff1b1c1b, DEFAULT_ACCENT=0xffffd528,
        DEFAULT_HEADING=0xff755000, MUTED=0xff575b60, CARD=0xff202526, CARD_MUTED=0xffb8c1c9, WINNER=0xff82dd99;
    private int accent=DEFAULT_ACCENT, accentInk=INK, cardAccent=DEFAULT_ACCENT, heading=DEFAULT_HEADING;

    private static int themeColor(JSONObject theme, String key, int fallback) {
        String value=theme==null?"":theme.optString(key).trim();
        return value.matches("#[0-9a-fA-F]{6}")?Color.parseColor(value):fallback;
    }

    private static double contrast(int foreground, int background) {
        double a=Color.luminance(foreground), b=Color.luminance(background);
        return (Math.max(a,b)+0.05)/(Math.min(a,b)+0.05);
    }

    private void applyTournamentTheme() {
        JSONObject metadata=tournament==null?null:tournament.optJSONObject("tournament");
        JSONObject theme=metadata==null?null:metadata.optJSONObject("theme");
        accent=themeColor(theme,"primaryColor",DEFAULT_ACCENT);
        accentInk=contrast(INK,accent)>=4.5?INK:
            (contrast(Color.WHITE,accent)>=4.5?Color.WHITE:Color.BLACK);
        int secondary=themeColor(theme,"secondaryColor",accent);
        cardAccent=contrast(secondary,CARD)>=4.5?secondary:
            (contrast(accent,CARD)>=4.5?accent:Color.WHITE);
        heading=contrast(secondary,BG)>=4.5?secondary:
            (contrast(accent,BG)>=4.5?accent:DEFAULT_HEADING);
        if(getPreferences(0).getBoolean("highContrast",false)){
            accent=0xffffd700; accentInk=0xff000000; cardAccent=0xffffd700; heading=0xffffd700;
        }
    }

    private final Handler clock=new Handler(Looper.getMainLooper());
    private final ExecutorService io=Executors.newSingleThreadExecutor();
    private final Map<String,String> seen=new HashMap<>();
    private final Set<String> updatedGames=new HashSet<>();
    private final Map<String,String> pending=new LinkedHashMap<>();
    private final TeamLogos teamLogos=new TeamLogos();
    private GestureDetector gestureDetector;
    private WebView model;
    private JSONObject tournament, ranks;
    private LinearLayout shell, content;
    private ScrollView scroll;
    private TextView sourceStatus;
    private Uri folder;
    private String sharedEndpoint="", lastSharedSnapshot="";
    private String token="", dropboxPath="/Game Reports", sourceMessage="Choose a report source";
    private String division="", field="", query="", logQuery="", tab="Scores", selectedGame="", selectedRosterTeam="";
    private boolean appUnlocked=false, authRegistration;
    private String category="";
    private boolean profilePage=true,editingRoster;
    private String section="Profile";
    private String pendingExportTeamId="";
    private EditText loginPassword;
    private String lock(){return coach()?getPreferences(0).getString("profile:teamId",""):"";}
    private void page(String name){
        section=name;editingRoster=false;profilePage=true;selectedGame="";selectedRosterTeam="";render(false);
    }
    private void notice(String text){Toast.makeText(this,text,Toast.LENGTH_LONG).show();}

    private android.content.SharedPreferences securePrefs() {
        return getPreferences(0);
    }
    private boolean coach(){return getPackageName().endsWith("gametimecoach");}
    private boolean organizer(){return getPackageName().endsWith("gametimeorganizer");}
    private String tournamentId(){return tournament.optJSONObject("tournament").optString("id");}
    private void restoreLock(){division=getPreferences(0).getString("division:"+tournamentId(),"");category=getPreferences(0).getString("category:"+tournamentId(),"");}
    private boolean ready, foreground, loading, busy;
    private String pendingIncomingJson;
    private int generation;
    private int syncFailures=0;
    private void schedulePoll(){
        long delay=Math.min(5000L*(1L<<Math.min(syncFailures,4)),60000L);
        clock.removeCallbacks(poll);
        if(foreground) clock.postDelayed(poll,delay);
    }
    private final Runnable poll=new Runnable() {
        @Override public void run() {
            scan();
            if(foreground && !busy) schedulePoll();
        }
    };

    private void handleIncomingIntent(Intent intent) {
        if (intent != null && (Intent.ACTION_VIEW.equals(intent.getAction()) || Intent.ACTION_SEND.equals(intent.getAction()))) {
            Uri uri = intent.getData();
            if (uri == null && intent.getParcelableExtra(Intent.EXTRA_STREAM) != null) {
                uri = intent.getParcelableExtra(Intent.EXTRA_STREAM);
            }
            if (uri != null) {
                final Uri fileUri = uri;
                io.execute(() -> {
                    try {
                        String raw = ReportSource.read(getContentResolver().openInputStream(fileUri), 8 * 1024 * 1024);
                        runOnUiThread(() -> {
                            if (!ready) {
                                pendingIncomingJson = raw;
                                return;
                            }
                            dispatchIncomingJson(raw);
                        });
                    } catch (Exception e) {
                        runOnUiThread(() -> notice("Failed to open file: " + e.getMessage()));
                    }
                });
            }
        }
    }

    private boolean isTournamentPackage(String raw) {
        try {
            JSONObject document = new JSONObject(raw.trim().replaceFirst("^\\uFEFF", ""));
            return document.optJSONObject("tournament") != null && document.optJSONArray("games") != null;
        } catch (Exception error) {
            return false;
        }
    }

    private void dispatchIncomingJson(String raw) {
        try {
            JSONObject document = new JSONObject(raw.trim().replaceFirst("^\\uFEFF", ""));
            if (document.optJSONObject("tournament") != null && document.optJSONArray("games") != null) {
                load(raw, true);
            } else if (document.has("teams") || document.has("roster")) {
                preview(raw);
            } else {
                importPlayerProfileJson(raw);
            }
        } catch (Exception error) {
            notice("Failed to open file: " + error.getMessage());
        }
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleIncomingIntent(intent);
    }

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        gestureDetector=new GestureDetector(this,new GestureDetector.SimpleOnGestureListener(){
            @Override public boolean onDown(MotionEvent event){return true;}
            @Override public boolean onFling(MotionEvent start,MotionEvent end,float velocityX,float velocityY){
                if(!organizer()||profilePage||!selectedGame.isEmpty()||tournament==null)return false;
                float dx=end.getX()-start.getX(),dy=end.getY()-start.getY();
                if(Math.abs(dx)<dp(80)||Math.abs(dx)<Math.abs(dy)*1.3f)return false;
                swipeOrganizerDivision(dx<0?1:-1);
                return true;
            }
        });
        if(state!=null){
            pendingPlayerJson=state.getString("pendingPlayerJson");
            appUnlocked=state.getBoolean("appUnlocked",false);
            profilePage=state.getBoolean("profilePage",true);
            section=state.getString("section","Profile");
            editingRoster=state.getBoolean("editingRoster",false);
            selectedRosterTeam=state.getString("rosterTeam","");
        }
        getWindow().setStatusBarColor(Color.BLACK);
        getWindow().setNavigationBarColor(Color.BLACK);
        getWindow().getDecorView().setSystemUiVisibility(0);
        migrateLegacyPasscode();
        sharedEndpoint=getPreferences(0).getString("sharedViewer","");
        token=securePrefs().getString("dropboxToken","");
        dropboxPath=getPreferences(0).getString("dropboxPath","/Game Reports");
        String savedFolder=getPreferences(0).getString("folder","");
        if (!savedFolder.isEmpty()) folder=Uri.parse(savedFolder);
        if (state!=null) {
            division=state.getString("division",""); category=state.getString("category",""); field=state.getString("field","");
            query=state.getString("query",""); logQuery=state.getString("logQuery","");
            tab=state.getString("tab","Scores"); selectedGame=state.getString("game","");
        }
        getPreferences(0).edit().putString("profile:role",organizer()?"organizer":coach()?"coach":"player").apply();
        handleIncomingIntent(getIntent());
        render(false);
        model=new WebView(this);
        model.getSettings().setJavaScriptEnabled(true);
        model.getSettings().setBlockNetworkLoads(true);
        model.getSettings().setAllowContentAccess(false);
        model.setWebViewClient(new WebViewClient() {
            @Override public void onPageFinished(WebView web, String url) {
                ready=true;if(profilePage)render(false);
                String incoming = pendingIncomingJson;
                pendingIncomingJson = null;
                if (incoming != null && isTournamentPackage(incoming)) {
                    dispatchIncomingJson(incoming);
                    return;
                }
                try {
                    File cacheFile = getFileStreamPath("tournament.json");
                    if (cacheFile.exists() && cacheFile.length() > 0) {
                        load(ReportSource.read(openFileInput("tournament.json"), 32*1024*1024), false);
                    } else {
                        scan();
                    }
                    if (incoming != null) dispatchIncomingJson(incoming);
                } catch (Exception error) {
                    status("Offline cache recovery failed: " + error.getMessage() + ". Scanning source...");
                    scan();
                    if (incoming != null) dispatchIncomingJson(incoming);
                }
            }
        });
        model.loadUrl("file:///android_asset/model.html");
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        if(pendingPlayerJson!=null)state.putString("pendingPlayerJson",pendingPlayerJson);
        state.putBoolean("appUnlocked",appUnlocked); state.putBoolean("profilePage",profilePage);
        state.putString("section",section); state.putBoolean("editingRoster",editingRoster);
        state.putString("rosterTeam",selectedRosterTeam);
        state.putString("division",division); state.putString("category",category);
        state.putString("field",field); state.putString("query",query); state.putString("logQuery",logQuery);
        state.putString("tab",tab); state.putString("game",selectedGame);
    }

    @Override protected void onStart(){super.onStart(); foreground=true; syncFailures=0; clock.post(poll); if(!appUnlocked)render(false);}
    @Override protected void onStop(){foreground=false;if(isFinishing())appUnlocked=false;clock.removeCallbacks(poll);super.onStop();}
    @Override protected void onDestroy(){io.shutdownNow(); teamLogos.close(); model.destroy(); super.onDestroy();}
    @Override public boolean dispatchTouchEvent(MotionEvent event){
        if(gestureDetector!=null)gestureDetector.onTouchEvent(event);
        return super.dispatchTouchEvent(event);
    }

    private void swipeOrganizerDivision(int step){
        List<JSONObject> divisions=objects(tournament,"divisions");
        if(divisions.isEmpty())return;
        int current=0;
        for(int i=0;i<divisions.size();i++)if(division.equals(divisions.get(i).optString("id"))){current=i+1;break;}
        int next=Math.floorMod(current+step,divisions.size()+1);
        division=next==0?"":divisions.get(next-1).optString("id");
        category="";field="";query="";selectedGame="";
        getPreferences(0).edit().putString("division:"+tournamentId(),division).putString("category:"+tournamentId(),"").apply();
        render(false);
    }

    private interface JsonAction {void run(JSONObject value) throws Exception;}
    private void evaluate(String expression, JsonAction action) {
        model.evaluateJavascript("JSON.stringify((()=>{try{return "+expression+
            "}catch(e){return {error:String(e.message||e)}}})())", raw -> {
            if (isDestroyed()) return;
            try {
                JSONObject value=new JSONObject((String)new JSONTokener(raw).nextValue());
                if (value.has("error")) throw new IOException(value.getString("error"));
                action.run(value);
            } catch (Exception error) {
                busy=false; loading=false; status(error.getMessage());notice(error.getMessage());
            }
        });
    }

    private void load(String raw, boolean reset) {
        final String viewer;
        String candidate="";
        if(reset)try{
            JSONObject source=new JSONObject(raw.trim().replaceFirst("^\\uFEFF","")).optJSONObject("reportSource");
            if(source!=null&&"viewer".equals(source.optString("type")))candidate=source.optString("url");
        }catch(Exception ignored){}
        viewer=candidate;
        loading=true;
        generation++;
        evaluate("loadTournament("+JSONObject.quote(raw)+")", value -> {
            tournament=value.getJSONObject("data"); ranks=value.getJSONObject("ranks");
            restoreLock(); if (reset) {profilePage=false;editingRoster=false;selectedRosterTeam="";field=""; query=""; selectedGame=""; tab="Scores";}
            seen.clear(); pending.clear();
            persist();
            loading=false; busy=false;
            render(false);
            if(reset&&viewer.isEmpty()&&!sharedEndpoint.isEmpty()){clearSharedViewer();}
            if(!viewer.isEmpty()){
                try{connectSharedViewer(viewer);}catch(Exception error){status("Imported tournament; invalid viewer link. Choose Report source.");}
            }else scan();
        });
    }

    private void persist() throws IOException {
        if (tournament == null) return;
        var file = new android.util.AtomicFile(getFileStreamPath("tournament.json"));
        var out = file.startWrite();
        try {
            out.write(tournament.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
            file.finishWrite(out);
            String key="games:"+tournamentId();
            evaluate("reportIndex()",index->{
                getPreferences(0).edit().putString(key,index.toString()).apply();
                if(profilePage&&!section.equals("Settings")&&!section.equals("Edit profile"))render(true);
            });
        } catch (IOException error) {
            file.failWrite(out);
            throw error;
        }
    }

    private void scan() {
        if (!appUnlocked || !ready || !foreground || loading || busy) return;
        if (!sharedEndpoint.isEmpty()) {scanShared(); return;}
        if (tournament==null || (folder==null && token.isEmpty())) return;
        busy=true;
        int current=generation;
        Uri chosen=folder;
        String secret=token, path=dropboxPath;
        Map<String,String> revisions=new HashMap<>(seen);
        Map<String,String> retry=new LinkedHashMap<>(pending);
        io.execute(() -> {
            try {
                var files=chosen==null?ReportSource.dropbox(secret,path):ReportSource.folder(this,chosen);
                Map<String,String> additions=new HashMap<>();
                for (ReportSource.Entry file:files) {
                    if (file.revision().equals(revisions.get(file.key()))) continue;
                    try {
                        String raw=ReportSource.open(this,file,secret);
                        new JSONObject(raw.trim().replaceFirst("^\\uFEFF",""));
                        retry.remove(file.key());
                        retry.put(file.key(),raw);
                        additions.put(file.key(),file.revision());
                    } catch (Exception ignored) { /* An incomplete sync should be retried. */ }
                }
                runOnUiThread(() -> {
                    if (isDestroyed() || current!=generation) return;
                    if (retry.isEmpty()) {
                        busy=false;
                        syncFailures=0;
                        if (sourceMessage.startsWith("Choose") || sourceMessage.startsWith("Report sync")) status("Watching reports");
                        schedulePoll();
                        return;
                    }
                    evaluate("ingestReports("+new JSONArray(retry.values())+")", value -> {
                        if (current!=generation) return;
                        JSONObject next=value.getJSONObject("data");
                        updatedGames.clear();
                        if(value.optInt("applied")>0){
                            for(JSONObject game:objects(next,"games")){
                                String id=game.optString("id");
                                if(!Objects.equals(scoreSignature(tournament,id),scoreSignature(next,id)))updatedGames.add(id);
                            }
                        }
                        tournament=next; ranks=value.getJSONObject("ranks");
                        if (value.optInt("applied")>0) persist();
                        seen.putAll(additions);
                        Set<String> waiting=new HashSet<>();
                        JSONArray queued=value.getJSONArray("waiting");
                        for(int i=0;i<queued.length();i++) waiting.add(queued.getString(i));
                        pending.clear();
                        retry.forEach((key,raw)->{if(waiting.contains(raw))pending.put(key,raw);});
                        busy=false;
                        syncFailures=0;
                        schedulePoll();
                        if(value.optInt("applied")>0) render(true);
                        updatedGames.clear();
                        status("Watching reports"+(value.optInt("rejected")>0?" · "+value.optInt("rejected")+" skipped":"")+
                            (pending.isEmpty()?"":" · "+pending.size()+" waiting for bracket teams"));
                    });
                });
            } catch (Exception error) {
                runOnUiThread(()->{if(!isDestroyed()&&current==generation){busy=false;syncFailures++;schedulePoll();status("Report sync: "+error.getMessage());}});
            }
        });
    }

    private void scanShared() {
        busy=true;
        int current=generation;
        String endpoint=sharedEndpoint;
        io.execute(()->{
            try {
                HttpsURLConnection connection=(HttpsURLConnection)URI.create(endpoint).toURL().openConnection();
                String raw;
                try {
                    connection.setInstanceFollowRedirects(false);
                    connection.setConnectTimeout(8000);
                    connection.setReadTimeout(8000);
                    try (InputStream input=connection.getInputStream()) {
                        raw=ReportSource.read(input,32*1024*1024);
                    }
                } finally {
                    connection.disconnect();
                }
                runOnUiThread(()->{
                    if (isDestroyed() || current!=generation) return;
                    if (raw.equals(lastSharedSnapshot)) {busy=false; syncFailures=0; schedulePoll(); return;}
                    evaluate("loadTournament("+JSONObject.quote(raw)+")",value->{
                        if (current!=generation) return;
                        tournament=value.getJSONObject("data");
                        ranks=value.getJSONObject("ranks");
                        restoreLock();
                        persist();
                        lastSharedSnapshot=raw;
                        busy=false;
                        syncFailures=0;
                        schedulePoll();
                        render(true);
                        status("Connected to Tournament Builder");
                    });
                });
            } catch(Exception error) {
                runOnUiThread(()->{
                    if (!isDestroyed() && current==generation) {
                        busy=false;
                        syncFailures++;
                        schedulePoll();
                        status("Could not refresh Tournament Builder. Retrying…");
                    }
                });
            }
        });
    }

    private void clearSharedViewer() {
        sharedEndpoint="";
        lastSharedSnapshot="";
        getPreferences(0).edit().remove("sharedViewer").apply();
    }

    private void connectSharedViewer(String link) throws Exception {
        URI uri=URI.create(link.trim());
        String query=uri.getRawQuery();
        if (!"https".equals(uri.getScheme()) || uri.getHost()==null ||
            uri.getRawUserInfo()!=null || uri.getRawFragment()!=null ||
            !"/".equals(uri.getPath()) || query==null || !query.matches("viewer=[A-Za-z0-9_-]{43}")) {
            throw new IllegalArgumentException();
        }
        sharedEndpoint=new URI("https",null,uri.getHost(),uri.getPort(),
            "/api/viewer/"+query.substring(7),null,null).toString();
        folder=null; token=""; securePrefs().edit().remove("dropboxToken").apply(); lastSharedSnapshot="";
        getPreferences(0).edit().remove("folder").putString("sharedViewer",sharedEndpoint).apply();
        sourceChanged();
    }

    private void sharedSettings() {
        EditText link=new EditText(this);
        link.setSingleLine();
        link.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_URI);
        new AlertDialog.Builder(this).setTitle("Tournament Builder viewer link")
            .setView(link).setNegativeButton("Cancel",null).setPositiveButton("Connect",(dialog,which)->{
                try {
                    connectSharedViewer(link.getText().toString());
                } catch(Exception invalid) {
                    status("Paste the HTTPS viewer link generated by Tournament Builder.");
                }
            }).show();
    }

    private void picker(boolean reports) {
        var intent=new Intent(reports?Intent.ACTION_OPEN_DOCUMENT_TREE:Intent.ACTION_OPEN_DOCUMENT);
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        if(!reports) {intent.setType("*/*");intent.addCategory(Intent.CATEGORY_OPENABLE);}
        startActivityForResult(intent,reports?2:1);
    }

    @Override protected void onActivityResult(int request,int result,Intent response) {
        super.onActivityResult(request,result,response);
        if(request==SAVE_PLAYER){
            String json=pendingPlayerJson;
            pendingPlayerJson=null;
            if(result!=RESULT_OK)return;
            if(json==null||response==null||response.getData()==null){notice("Reopen the profile and save again.");return;}
            try(OutputStream out=getContentResolver().openOutputStream(response.getData(),"wt")){
                if(out==null)throw new IOException("Unable to open file");
                out.write(json.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            }catch(Exception e){notice("Save failed · "+e.getMessage());return;}
            notice("JSON file saved");return;
        }
        if(result!=RESULT_OK || response==null || response.getData()==null)return;
        Uri uri=response.getData();
        if(request==6){
            io.execute(()->{
                try{
                    String raw=ReportSource.read(getContentResolver().openInputStream(uri),2*1024*1024);
                    runOnUiThread(()->importPlayerProfileJson(raw));
                }catch(Exception e){runOnUiThread(()->notice("Profile read failed · "+e.getMessage()));}
            });return;
        }
        if(request==5){
            try{
                String teamId=pendingExportTeamId.isEmpty()?lock():pendingExportTeamId;
                JSONObject team=teamsLocal().get(teamId);
                if(team!=null){
                    JSONArray roster=getTeamRoster(teamId);
                    JSONObject payload=rosterPayload(team,roster);
                    try(OutputStream out=getContentResolver().openOutputStream(uri)){
                        out.write(payload.toString(2).getBytes(java.nio.charset.StandardCharsets.UTF_8));
                    }
                    notice("Roster exported successfully");
                }
            }catch(Exception e){notice("Export failed · "+e.getMessage());}
            return;
        }
        if(request==4){
            io.execute(()->{
                try{
                    String raw=ReportSource.read(getContentResolver().openInputStream(uri),8*1024*1024);
                    runOnUiThread(()->preview(raw));
                }catch(Exception e){runOnUiThread(()->notice("Roster read failed · "+e.getMessage()));}
            });return;
        }
        if(request==3){
            try{
                getContentResolver().takePersistableUriPermission(uri,Intent.FLAG_GRANT_READ_URI_PERMISSION);
                displayPhoto(uri);
                portrait.setVisibility(View.VISIBLE);
                getPreferences(0).edit().putString("profile:photoUri",uri.toString()).apply();
            }catch(Exception e){Toast.makeText(this,"Cannot open this photo. Choose another image.",Toast.LENGTH_LONG).show();}
            return;
        }
        if(request==2) {
            try {
                getContentResolver().takePersistableUriPermission(uri,Intent.FLAG_GRANT_READ_URI_PERMISSION);
                clearSharedViewer(); folder=uri;token="";securePrefs().edit().remove("dropboxToken").apply();
                getPreferences(0).edit().putString("folder",uri.toString()).apply();
                sourceChanged();
            } catch(SecurityException error){status("This provider did not grant access to the folder.");}
        } else if(request==1 && ready) {
            io.execute(()->{
                try {
                    String raw=ReportSource.read(getContentResolver().openInputStream(uri),32*1024*1024);
                    runOnUiThread(()->{if(!isDestroyed())load(raw,true);});
                } catch(IOException error){runOnUiThread(()->status(error.getMessage()));}
            });
        }
    }

    private void sourceChanged(){
        generation++; busy=false; seen.clear(); pending.clear();
        status("Watching reports"); scan();
    }

    private void reportSettings(){
        new AlertDialog.Builder(this).setTitle("Report source").setItems(
            new String[]{"Tournament Builder viewer link","Watch Android folder","Connect Dropbox"},(dialog,index)->{
                if(index==0)sharedSettings();else if(index==1)picker(true);else dropboxSettings();
            }).show();
    }

    private void dropboxSettings(){
        LinearLayout fields=new LinearLayout(this);fields.setOrientation(LinearLayout.VERTICAL);fields.setPadding(dp(20),0,dp(20),0);
        EditText path=new EditText(this);path.setSingleLine();path.setHint("Folder path");path.setText(dropboxPath);fields.addView(path);
        EditText access=new EditText(this);access.setSingleLine();access.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_PASSWORD);
        access.setHint("Dropbox access token");fields.addView(access);
        new AlertDialog.Builder(this).setTitle("Read-only Dropbox access")
            .setMessage("Use a token with file metadata and content read access to the same folder your Builder watches. The token stays in memory for this session.")
            .setView(fields).setNegativeButton("Cancel",null).setPositiveButton("Connect",(dialog,which)->{
                if(access.getText().toString().trim().isEmpty())return;
                clearSharedViewer(); dropboxPath=path.getText().toString().trim();token=access.getText().toString().trim();folder=null;
                getPreferences(0).edit().remove("folder").putString("dropboxPath",dropboxPath).apply();
                securePrefs().edit().putString("dropboxToken",token).apply();
                sourceChanged();
            }).show();
    }

    private void status(String message){sourceMessage=message==null?"Could not read data":message;if(sourceStatus!=null)sourceStatus.setText(sourceMessage);}
    private int dp(int value){return Math.round(value*getResources().getDisplayMetrics().density);}
    private TextView label(LinearLayout target,String value,int size,int color,boolean bold){
        var text=new TextView(this);text.setText(value);text.setTextSize(size);text.setTextColor(color);
        if(bold)text.setTypeface(Typeface.DEFAULT,Typeface.BOLD);
        text.setPadding(0,dp(3),0,dp(3));target.addView(text);return text;
    }
    private void button(LinearLayout target,String title,Runnable action){
        var button=new Button(this);button.setText(title);button.setAllCaps(false);
        button.setTextColor(INK);button.setBackgroundTintList(ColorStateList.valueOf(0xfff0ead9));
        button.setOnClickListener(v->action.run());target.addView(button);
    }
    private LinearLayout row(LinearLayout target){
        var horizontal=new HorizontalScrollView(this);horizontal.setHorizontalScrollBarEnabled(false);
        var row=new LinearLayout(this);horizontal.addView(row);target.addView(horizontal);return row;
    }

    private static List<JSONObject> objects(JSONObject object,String key){
        return objects(object==null?null:object.optJSONArray(key));
    }
    private static List<JSONObject> objects(JSONArray array){
        var list=new ArrayList<JSONObject>();
        if(array!=null)for(int i=0;i<array.length();i++){JSONObject item=array.optJSONObject(i);if(item!=null)list.add(item);}
        return list;
    }
    private JSONObject byId(String list,String id){
        return objects(tournament,list).stream().filter(item->item.optString("id").equals(id)).findFirst().orElse(new JSONObject());
    }
    private static String scoreSignature(JSONObject tournament,String id){
        JSONObject state=tournament.optJSONObject("builderResults");
        if(state==null)return "";
        for(String key:new String[]{"reports","halftime"}){
            JSONObject entries=state.optJSONObject(key);
            JSONObject score=entries==null?null:entries.optJSONObject(id);
            if(score!=null)return key+":"+score.optInt("home")+":"+score.optInt("away");
        }
        return "";
    }

    private JSONObject result(String map,JSONObject game){
        JSONObject state=tournament.optJSONObject("builderResults"), entries=state==null?null:state.optJSONObject(map);
        return entries==null?null:entries.optJSONObject(game.optString("id"));
    }
    private String fieldName(JSONObject game){return byId("fields",game.optString("fieldId")).optString("name","Field TBD");}
    private String date(JSONObject game){
        long time=game.optLong("scheduledTimeMillis");
        return time>0?DateFormat.getDateTimeInstance(DateFormat.MEDIUM,DateFormat.SHORT).format(new Date(time)):"Time TBD";
    }
    private boolean finalGame(JSONObject game){return result("reports",game)!=null || game.optString("status").equals("COMPLETED");}
    private String gameStatus(JSONObject game){
        if(finalGame(game))return "Completed";
        if(result("halftime",game)!=null)return "Halftime · In progress";
        return game.optString("status").equals("IN_PROGRESS")?"In progress":"Scheduled";
    }
    private String matchup(JSONObject game){
        JSONObject score=result("reports",game);
        if(score==null && !finalGame(game))score=result("halftime",game);
        String a=game.optString("homeTeamName","TBD"), b=game.optString("awayTeamName","TBD");
        return score==null?a+" vs "+b:a+" "+score.optInt("home")+" – "+score.optInt("away")+" "+b;
    }
    private boolean divisionMatches(JSONObject item){
        if(organizer()){
            if(!division.isEmpty()&&!division.equals(item.optString("divisionId")))return false;
            String itemCategory=item.has("categoryId")?item.optString("categoryId"):item.optString("id");
            return category.isEmpty()||category.equals(itemCategory);
        }
        return !division.isEmpty()&&!category.isEmpty()&&division.equals(item.optString("divisionId"))&&
            category.equals(item.has("categoryId")?item.optString("categoryId"):item.optString("id"));
    }
    private void selectFilter(String key,String title,java.util.function.Consumer<String> action){
        List<JSONObject> options=objects(tournament,key);
        String[] labels=new String[options.size()+1];labels[0]="All "+key;
        for(int i=0;i<options.size();i++)labels[i+1]=options.get(i).optString("name");
        new AlertDialog.Builder(this).setTitle(title).setItems(labels,(dialog,index)->{
            action.accept(index==0?"":options.get(index-1).optString("id"));render(false);
        }).show();
    }

    private void render(boolean keepScroll){
        if(!appUnlocked){showLoginScreen();return;}
        if(keepScroll&&profilePage&&(section.equals("Edit profile")||section.equals("Settings")))return;
        applyTournamentTheme();
        int y=keepScroll&&scroll!=null?scroll.getScrollY():0;
        shell=new LinearLayout(this);shell.setOrientation(LinearLayout.VERTICAL);shell.setBackgroundColor(BG);
        shell.setPadding(dp(14),dp(6),dp(14),0);
        shell.setOnApplyWindowInsetsListener((view,insets)->{
            if(android.os.Build.VERSION.SDK_INT>=30){
                var bars=insets.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout());
                view.setPadding(dp(14)+bars.left,dp(6)+bars.top,dp(14)+bars.right,bars.bottom);
            }
            return insets;
        });
        setContentView(shell);
        LinearLayout bar=new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(2),0,dp(6),0);
        bar.setBackground(surface(accent,accent,12));
        shell.addView(bar);
        Button menu=new Button(this);
        menu.setText("☰");menu.setTextSize(21);menu.setTextColor(accentInk);
        menu.setBackgroundColor(0);menu.setPadding(0,0,0,0);menu.setContentDescription("Menu");
        bar.addView(menu,new LinearLayout.LayoutParams(dp(48),dp(48)));
        menu.setOnClickListener(v->openMenu(v,false));
        TextView title=label(bar,"GAME TIME",17,accentInk,true);
        title.setSingleLine();title.setAutoSizeTextTypeUniformWithConfiguration(10,17,1,android.util.TypedValue.COMPLEX_UNIT_SP);
        title.setLayoutParams(new LinearLayout.LayoutParams(0,dp(48),1));
        title.setGravity(Gravity.CENTER_VERTICAL);
        Button views=new Button(this);
        views.setAllCaps(false);views.setText("Select view ▾");views.setTextColor(INK);
        views.setBackgroundTintList(ColorStateList.valueOf(0xfff0ead9));
        views.setOnClickListener(v->openMenu(v,true));bar.addView(views);
        // Keep the original menu route, and expose the same action immediately on Coach screens.
        if(coach())button(shell,"Live referee scoreboard",this::openLiveCoach);
        sourceStatus=null;
        scroll=new ScrollView(this);shell.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        content=new LinearLayout(this);content.setOrientation(LinearLayout.VERTICAL);scroll.addView(content);
        if(profilePage){
            if(section.equals("Settings")||section.equals("Edit profile"))profile();
            else if(section.equals("Create Roster"))createRosterForm();
            else if(section.equals("Rosters"))rosters();
            else dashboard();
            return;
        }
        if(tournament==null){label(content,organizer()?"Open ☰ and choose a tournament report source to begin.":"Open ☰ and choose Import tournament to begin.",19,INK,true);return;}
        if(!organizer()&&!divisionMatches(byId("categories",category))){button(content,"Choose division and category",this::chooseLock);return;}
        if(!selectedGame.isEmpty()&&divisionMatches(byId("games",selectedGame))){
            details(byId("games",selectedGame));
        }else if(coach()&&!selectedRosterTeam.isEmpty()){
            rosterManagement();
        }else {
            label(content,tournament.optJSONObject("tournament").optString("name"),18,INK,true);
            List<JSONObject> games=objects(tournament,"games").stream().filter(this::divisionMatches).collect(java.util.stream.Collectors.toList());
            switch(tab){case "Tournament Log"->tournamentLog(games);case "Standings"->standings();case "Bracket"->bracket(games);case "Player stats"->showPlayerTotals();case "Rosters"->rosterManagement();default->scores(games);}
        }
        ScrollView pane=scroll;pane.post(()->pane.scrollTo(0,y));
        if (!keepScroll) animateContent(content, 8);
        else if (updatedGames.contains(selectedGame)) animateContent(content, 0);
    }

    private void navigate(String page){
        section="Profile";editingRoster=false;profilePage=page.equals("My profile");
        if(!profilePage)tab=page;
        selectedGame="";selectedRosterTeam="";render(false);
    }
    private void openHome(){if(organizer())navigate("Tournament Log");else page("Profile");}
    private void openLiveCoach(){
        if(coach())startActivity(new Intent(this,LiveCoachActivity.class));
    }
    private void openMenu(android.view.View anchor,boolean views){
        PopupMenu popup=new PopupMenu(this,anchor);
        var menu=popup.getMenu();
        java.util.function.BiConsumer<String,Runnable> add=(name,action)->
            menu.add(name).setOnMenuItemClickListener(item->{action.run();return true;});
        if(coach())add.accept("Live referee scoreboard",this::openLiveCoach);
        if(views){
            String[] pages=organizer()?new String[]{"Tournament Log","Scores","Standings","Bracket","Player stats"}:
                new String[]{"Scores","Standings","Bracket","Player stats"};
            for(String page:pages){
                add.accept(page,()->navigate(page));
                menu.getItem(menu.size()-1).setCheckable(true).setChecked(!profilePage&&tab.equals(page));
            }
        }else if(organizer()){
            if(!selectedGame.isEmpty())add.accept("Back to Tournament Log",()->navigate("Tournament Log"));
            add.accept("Tournament Log",()->navigate("Tournament Log"));
            add.accept("Import tournament",()->picker(false));
            add.accept("Review coach roster",()->{
                Intent pick=new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*").addCategory(Intent.CATEGORY_OPENABLE);
                startActivityForResult(pick,4);
            });
            add.accept("Report source",this::reportSettings);
            add.accept("Settings",()->page("Settings"));
            if(tournament!=null)add.accept(division.isEmpty()?"All divisions and categories":"Change division and category",this::chooseLock);
            if(sourceMessage!=null&&!sourceMessage.isBlank())menu.add(sourceMessage).setEnabled(false);
        }else{
            if(!selectedGame.isEmpty())add.accept("Back to "+tab,()->navigate(tab));
            add.accept(coach()?"Team profile":"Profile",()->page("Profile"));
            add.accept("Edit profile",()->page("Edit profile"));
            if(!coach()){
                add.accept("Send Profile to Coach",()->sharePlayerProfile(getPreferences(0).getString("playerId","")));
                if(tournament!=null&&ready)add.accept("Export tournament stats",()->evaluate("personalTotals("+JSONObject.quote(getPreferences(0).getString("playerId",""))+")",this::shareStatsCsv));
                add.accept("My Teams",()->page("My Teams"));
                var stats=menu.addSubMenu("Statistics");
                for(String mode:new String[]{"Career","Season","Month","Year","My Teams","Game History","Tournaments"})
                    stats.add(mode).setOnMenuItemClickListener(item->{page(mode);return true;});
                add.accept("Game History",()->page("Game History"));
                add.accept("Tournaments",()->page("Tournaments"));
            }else add.accept("Statistics",()->navigate("Player stats"));
            var roster=menu.addSubMenu("Rosters");
            roster.add("My Rosters").setOnMenuItemClickListener(item->{page("Rosters");return true;});
            roster.add("Create Roster").setOnMenuItemClickListener(item->{section="Create Roster";editingRoster=true;profilePage=true;selectedGame="";selectedRosterTeam="";render(false);return true;});
            roster.add("Edit Roster").setOnMenuItemClickListener(item->{editingRoster=true;profilePage=true;section="Rosters";selectedGame="";render(false);return true;});
            roster.add("Import Roster").setOnMenuItemClickListener(item->{
                Intent pick=new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*").addCategory(Intent.CATEGORY_OPENABLE);
                startActivityForResult(pick,4);return true;
            });
            roster.add("Send Roster").setOnMenuItemClickListener(item->{selectTeamAndSend();return true;});
            roster.add("Export Roster").setOnMenuItemClickListener(item->{selectTeamAndExport();return true;});
            add.accept("Game schedule",()->navigate("Scores"));
            add.accept("Settings",()->page("Settings"));
            add.accept("Switch or create profile",this::profileSelectorDialog);
            add.accept("Import tournament",()->picker(false));
            add.accept("Report source",this::reportSettings);
            if(!profilePage&&tournament!=null){
                add.accept("Division · "+byId("categories",category).optString("name"),this::chooseLock);
                if(tab.equals("Scores")){
                    add.accept(field.isEmpty()?"All fields":byId("fields",field).optString("name"),
                        ()->selectFilter("fields","Select field",value->field=value));
                    add.accept(query.isEmpty()?"Search team":"Team · "+query,this::search);
                }
            }
            if(sourceMessage!=null&&!sourceMessage.isBlank())menu.add(sourceMessage).setEnabled(false);
        }
        popup.show();
    }
    private ImageView portrait;
    private void displayPhoto(Uri uri)throws Exception{
        if(android.os.Build.VERSION.SDK_INT>=28){
            var source=android.graphics.ImageDecoder.createSource(getContentResolver(),uri);
            portrait.setImageBitmap(android.graphics.ImageDecoder.decodeBitmap(source,(decoder,info,input)->{
                int edge=Math.max(info.getSize().getWidth(),info.getSize().getHeight());
                decoder.setTargetSampleSize(Math.max(1,(edge+767)/768));
            }));
            return;
        }
        var options=new android.graphics.BitmapFactory.Options();
        options.inJustDecodeBounds=true;
        try(var stream=getContentResolver().openInputStream(uri)){android.graphics.BitmapFactory.decodeStream(stream,null,options);}
        options.inJustDecodeBounds=false;options.inSampleSize=1;
        while(Math.max(options.outWidth,options.outHeight)/options.inSampleSize>768)options.inSampleSize*=2;
        try(var stream=getContentResolver().openInputStream(uri)){
            var image=android.graphics.BitmapFactory.decodeStream(stream,null,options);
            if(image==null)throw new IOException();
            portrait.setImageBitmap(image);
        }
    }
    private void chooseLock(){
        List<JSONObject> choices=objects(tournament,"categories");
        int offset=organizer()?1:0;
        String[] labels=new String[choices.size()+offset];
        if(organizer())labels[0]="All divisions and categories";
        for(int i=0;i<choices.size();i++){JSONObject c=choices.get(i);labels[i+offset]=byId("divisions",c.optString("divisionId")).optString("name")+" / "+c.optString("name");}
        new AlertDialog.Builder(this).setTitle("Select tournament division and category").setItems(labels,(d,i)->{
            if(organizer()&&i==0){division="";category="";}
            else {JSONObject c=choices.get(i-offset);division=c.optString("divisionId");category=c.optString("id");}
            selectedGame="";field="";query="";
            getPreferences(0).edit().putString("division:"+tournamentId(),division).putString("category:"+tournamentId(),category).apply();render(false);
        }).show();
    }
    private void chooseOrganizerDivision(){
        List<JSONObject> choices=objects(tournament,"divisions");
        String[] labels=new String[choices.size()+1];
        labels[0]="All divisions";
        for(int i=0;i<choices.size();i++)labels[i+1]=choices.get(i).optString("name");
        new AlertDialog.Builder(this).setTitle("Select division").setItems(labels,(d,i)->{
            division=i==0?"":choices.get(i-1).optString("id");
            category="";selectedGame="";field="";query="";
            getPreferences(0).edit().putString("division:"+tournamentId(),division).putString("category:"+tournamentId(),"").apply();
            render(false);
        }).show();
    }
    private void profile(){
        var prefs=getPreferences(0);
        String id=prefs.getString("playerId","");
        if(id.isEmpty()){id=UUID.randomUUID().toString();prefs.edit().putString("playerId",id).apply();}
        final String identity=id;
        if(section.equals("Edit profile")){
        label(content,coach()?"Coach profile":"My profile",22,INK,true);
        portrait=new ImageView(this);
        portrait.setScaleType(ImageView.ScaleType.CENTER_CROP);
        portrait.setContentDescription("Profile photo");
        portrait.setImageResource(android.R.drawable.ic_menu_camera);
        portrait.setBackground(surface(0xffeae5d7,accent,12));
        var size=new LinearLayout.LayoutParams(dp(112),dp(112));size.gravity=Gravity.CENTER_HORIZONTAL;
        content.addView(portrait,size);
        String photo=prefs.getString("profile:photoUri","");
        if(!photo.isEmpty())try{displayPhoto(Uri.parse(photo));}catch(Exception ignored){}
        button(content,"Choose Profile Photo",this::chooseProfilePhoto);

        String[] keys=coach()?new String[]{"name","team","league"}:new String[]{"name","number","division","category","team","league","primaryPosition","secondaryPosition"};
        Map<String,EditText> edits=new LinkedHashMap<>();
        for(String key:keys){label(content,key,14,INK,true);EditText e=new EditText(this);e.setSingleLine();e.setText(prefs.getString("profile:"+key,""));content.addView(e);edits.put(key,e);}

        label(content,"Bio / Description",14,INK,true);
        EditText bioEdit=new EditText(this);bioEdit.setHint("Tell us about yourself");bioEdit.setMinLines(3);bioEdit.setGravity(Gravity.TOP);
        bioEdit.setText(prefs.getString("profile:bio",""));
        content.addView(bioEdit);

        button(content,"Save profile",()->{
            var editor=prefs.edit();
            edits.forEach((k,e)->editor.putString("profile:"+k,e.getText().toString().trim()));
            editor.putString("profile:bio",bioEdit.getText().toString().trim());
            editor.apply();
            saveCurrent();page("Profile");Toast.makeText(this,"Profile saved on this device",Toast.LENGTH_SHORT).show();
        });

        label(content,"Local profile · ID "+identity,12,MUTED,false);
        sourceStatus=label(content,sourceMessage,13,MUTED,false);
        if(!coach())button(content,"Send Profile to Coach",()->sharePlayerProfile(identity));

        return;
        }
        label(content,"Settings",22,INK,true);
        sourceStatus=label(content,sourceMessage,14,MUTED,false);
        boolean passwordSet=!securePrefs().getString("auth_password_hash","").isEmpty();
        button(content,"Login Password: "+(passwordSet?"Set (Tap to change)":"Not set"),this::setupPasswordDialog);

        boolean contrastMode=prefs.getBoolean("highContrast",false);
        button(content,"High contrast mode: "+(contrastMode?"ON":"OFF"),()->{
            prefs.edit().putBoolean("highContrast",!contrastMode).apply();
            render(false);
        });
    }
    private void search(){
        EditText search=new EditText(this);search.setSingleLine();search.setText(query);
        new AlertDialog.Builder(this).setTitle("Search team").setView(search).setNegativeButton("Clear",(d,w)->{query="";render(false);})
            .setPositiveButton("Search",(d,w)->{query=search.getText().toString().trim();render(false);}).show();
    }
    private void scores(List<JSONObject> games){
        Map<String,List<JSONObject>> groups=new LinkedHashMap<>();
        for(JSONObject item:objects(tournament,"fields"))groups.put(item.optString("id"),new ArrayList<>());
        for(JSONObject game:games){
            String id=game.optString("fieldId");
            String teams=game.optString("homeTeamName")+" "+game.optString("awayTeamName");
            if(divisionMatches(game)&&(field.isEmpty()||field.equals(id))&&teams.toLowerCase(Locale.ROOT).contains(query.toLowerCase(Locale.ROOT)))
                groups.computeIfAbsent(id,k->new ArrayList<>()).add(game);
        }
        boolean empty=true;
        for(var group:groups.values()){
            if(group.isEmpty())continue;
            empty=false;
            group.sort(Comparator.comparingLong(game->game.optLong("scheduledTimeMillis")));
            label(content,fieldName(group.get(0))+" · "+group.stream().filter(this::finalGame).count()+" of "+group.size()+" completed",18,heading,true);
            group.forEach(game->card(game,""));
        }
        if(empty)label(content,"No games match these filters.",16,MUTED,false);
    }

    private void tournamentLog(List<JSONObject> games){
        label(content,"Tournament Log",22,heading,true);
        String selectedDivisionName=division.isEmpty()?"All divisions":byId("divisions",division).optString("name","Selected division");
        button(content,"Division: "+selectedDivisionName+" ▾",this::chooseOrganizerDivision);
        label(content,"Swipe left or right to change divisions.",13,MUTED,false);
        List<JSONObject> categories=objects(tournament,"categories").stream()
            .filter(this::divisionMatches).collect(java.util.stream.Collectors.toList());
        StringJoiner names=new StringJoiner(" · ");
        for(JSONObject item:categories){
            String divisionName=byId("divisions",item.optString("divisionId")).optString("name");
            names.add(divisionName.isBlank()?item.optString("name"):divisionName+" / "+item.optString("name"));
        }
        label(content,"Divisions and categories ("+categories.size()+")",16,heading,true);
        if(names.length()>0)label(content,names.toString(),14,MUTED,false);
        label(content,"Games ("+games.size()+")",18,heading,true);
        if(games.isEmpty()){
            label(content,"No games in this tournament view yet.",16,MUTED,false);
            return;
        }
        games.sort(Comparator.comparingLong(game->game.optLong("scheduledTimeMillis",Long.MAX_VALUE)));
        for(JSONObject game:games)card(game,"");
    }

    private GradientDrawable surface(int fill,int stroke,int radius){
        var drawable=new GradientDrawable();
        drawable.setColor(fill);
        drawable.setStroke(dp(1),stroke);
        drawable.setCornerRadius(dp(radius));
        return drawable;
    }

    private void animateContent(View target,int distance){
        if(Settings.Global.getFloat(getContentResolver(),Settings.Global.ANIMATOR_DURATION_SCALE,1f)==0f)return;
        target.setAlpha(.72f);
        target.setTranslationY(dp(distance));
        target.animate().alpha(1f).translationY(0f).setDuration(220).start();
    }

    private void card(JSONObject game,String round){
        JSONObject categoryItem=byId("categories",game.optString("categoryId"));
        String category=categoryItem.optString("name");
        if(organizer()){
            String divisionName=byId("divisions",categoryItem.optString("divisionId")).optString("name");
            if(!divisionName.isBlank())category=divisionName+" / "+category;
        }
        var panel=new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(14),dp(10),dp(14),dp(10));
        var spacing=new LinearLayout.LayoutParams(-1,-2);
        spacing.setMargins(0,dp(4),0,dp(8));
        content.addView(panel,spacing);
        boolean completed=finalGame(game);
        JSONObject score=result(completed?"reports":"halftime",game);
        boolean active=gameStatus(game).contains("progress");
        boolean homeWon=completed && score!=null && score.optInt("home")>score.optInt("away");
        boolean awayWon=completed && score!=null && score.optInt("away")>score.optInt("home");
        var frame=new android.graphics.drawable.LayerDrawable(new android.graphics.drawable.Drawable[]{
            surface(completed?WINNER:accent,completed?WINNER:accent,6),
            surface(CARD,completed?WINNER:0xff51594f,6)
        });
        frame.setLayerInset(1,dp(2),0,0,0);
        panel.setBackground(new RippleDrawable(ColorStateList.valueOf((accent & 0x00ffffff) | 0x55000000),frame,null));
        label(panel,date(game)+" · "+fieldName(game),13,cardAccent,true);
        String stage=round.isEmpty()?category:round;
        if(!stage.isEmpty())label(panel,stage,12,CARD_MUTED,false);
        teamLine(panel,game,score,"home",homeWon?WINNER:Color.WHITE);
        var divider=new View(this);
        divider.setBackgroundColor(0xff424948);
        panel.addView(divider,new LinearLayout.LayoutParams(-1,dp(1)));
        teamLine(panel,game,score,"away",awayWon?WINNER:Color.WHITE);
        label(panel,gameStatus(game),12,active?cardAccent:CARD_MUTED,false);
        Runnable open=()->{selectedGame=game.optString("id");render(false);};
        if(completed && score!=null){
            button(panel,"View report",open);
            var action=(Button)panel.getChildAt(panel.getChildCount()-1);
            action.setTextColor(Color.WHITE);
            action.setBackgroundTintList(ColorStateList.valueOf(0xff373e3e));
            action.setLayoutParams(new LinearLayout.LayoutParams(-2,-2));
        }
        panel.setContentDescription(date(game)+", "+fieldName(game)+", "+matchup(game)+", "+gameStatus(game));
        panel.setFocusable(true);
        panel.setOnClickListener(v->open.run());
        if(updatedGames.contains(game.optString("id")))animateContent(panel,0);
    }

    private void teamLine(LinearLayout panel,JSONObject game,JSONObject score,String side,int color){
        var row=new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        panel.addView(row);
        teamLogo(row,game.optString(side+"TeamId"));
        TextView team=label(row,game.optString(side+"TeamName","TBD"),16,color,true);
        team.setLayoutParams(new LinearLayout.LayoutParams(0,-2,1));
        if(score!=null) label(row,score.optString(side),20,color,true);
    }

    private void teamLogo(LinearLayout row,String teamId){
        if(teamId.isEmpty())return;
        String source=byId("teams",teamId).optString("logoUrl");
        if(source.isBlank())try{source=new JSONObject(getPreferences(0).getString("club:"+teamId,"{}")).optString("logoUrl");}catch(Exception ignored){}
        if(!TeamLogos.supports(source))return;
        var logo=new ImageView(this);
        logo.setScaleType(ImageView.ScaleType.FIT_CENTER);
        logo.setPadding(dp(2),dp(2),dp(2),dp(2));
        logo.setBackground(surface(Color.WHITE,Color.WHITE,5));
        logo.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        logo.setVisibility(View.GONE);
        var size=new LinearLayout.LayoutParams(dp(56),dp(56));
        size.setMarginEnd(dp(8));
        row.addView(logo,size);
        teamLogos.load(source,logo);
    }

    private void standings(){
        for(JSONObject category:objects(tournament,"categories")){
            if(!divisionMatches(category))continue;
            label(content,category.optString("name"),20,heading,true);
            JSONArray groups=ranks.optJSONArray(category.optString("id"));
            if(groups==null)continue;
            for(int p=0;p<groups.length();p++){
                if(groups.length()>1)label(content,"Pool "+(p+1),16,heading,true);
                int rank=0;
                for(JSONObject team:objects(groups.optJSONArray(p))){
                    var teamRow=new LinearLayout(this);
                    teamRow.setGravity(Gravity.CENTER_VERTICAL);
                    content.addView(teamRow);
                    teamLogo(teamRow,team.optString("id"));
                    label(teamRow,(++rank)+". "+team.optString("name"),16,INK,true);
                    label(content,team.optInt("wins")+"–"+team.optInt("losses")+"–"+team.optInt("ties")+" W–L–T   ·   "+
                        team.optInt("for")+" PF   ·   "+team.optInt("against")+" PA   ·   "+team.optInt("diff")+" +/−",14,MUTED,false);
                }
            }
        }
    }

    private void bracket(List<JSONObject> games){
        JSONObject state=tournament.optJSONObject("builderResults");
        JSONObject brackets=state==null?null:state.optJSONObject("brackets");
        Set<String> included=new HashSet<>();
        for(JSONObject category:objects(tournament,"categories")){
            if(!divisionMatches(category))continue;
            String id=category.optString("id");
            JSONObject tree=brackets==null?null:brackets.optJSONObject(id);
            List<JSONObject> remaining=games.stream().filter(g->id.equals(g.optString("categoryId"))&&
                (g.optBoolean("reservation")||g.has("poolFinish")||g.has("builderBracket"))).collect(java.util.stream.Collectors.toList());
            if(tree==null&&remaining.isEmpty())continue;
            label(content,category.optString("name"),20,heading,true);
            if(tree!=null){
                for(JSONObject match:objects(tree,"nodes")){
                    JSONObject game=byId("games",match.optString("gameId"));
                    if(game.has("id")&&divisionMatches(game)){included.add(game.optString("id"));card(game,match.optString("label"));}
                    else if(!match.optBoolean("inactive")) label(content,match.optString("label")+" · Awaiting matchup",14,MUTED,false);
                }
                if(tree.has("champion")){
                    label(content,"🏆 Champion · "+byId("teams",tree.optString("champion")).optString("name"),20,WINNER,true);
                }
            }
            remaining.stream().filter(g->!included.contains(g.optString("id"))).forEach(g->card(g,g.optString("poolFinish","Playoffs")));
        }
        if(content.getChildCount()==0)label(content,"No playoff bracket in this tournament.",16,MUTED,false);
    }

    private void details(JSONObject game){
        if(!game.has("id")){label(content,"This matchup is no longer scheduled.",16,MUTED,false);return;}
        if(organizer()){
            JSONObject item=byId("categories",game.optString("categoryId"));
            String divisionName=byId("divisions",item.optString("divisionId")).optString("name");
            label(content,divisionName+" / "+item.optString("name"),14,heading,true);
        }
        label(content,date(game)+" · "+fieldName(game),16,heading,true);
        LinearLayout scoreboard=new LinearLayout(this);
        scoreboard.setOrientation(LinearLayout.VERTICAL);
        scoreboard.setPadding(dp(16),dp(12),dp(16),dp(12));
        scoreboard.setBackground(surface(accent,accent,16));
        content.addView(scoreboard);
        JSONObject score=result(finalGame(game)?"reports":"halftime",game);
        teamLine(scoreboard,game,score,"home",accentInk);
        teamLine(scoreboard,game,score,"away",accentInk);
        label(content,gameStatus(game),16,heading,true);
        for(String side:new String[]{"home","away"}){
            JSONObject team=byId("teams",game.optString(side+"TeamId"));
            label(content,game.optString(side+"TeamName")+" roster",19,heading,true);
            for(JSONObject player:objects(team,"roster"))
                label(content,"#"+player.optString("number",player.optString("jerseyNumber"))+" "+player.optString("name"),16,INK,false);
        }
        JSONObject report=result("reports",game);
        if(report==null)return;
        LinearLayout destination=content;
        evaluate("gameDetails("+JSONObject.quote(game.optString("id"))+")", stats -> {
            if(destination!=content)return;
            showPlayerStats(destination, stats);
            var events=objects(stats,"log");
            if(events.isEmpty()){
                label(destination,report.optString("text"),15,MUTED,false);
                return;
            }
            label(destination,"Game log",19,heading,true);
            if(!logQuery.isEmpty()) {
                label(destination,"Filtered log ("+logQuery+")",15,heading,true);
                button(destination,"Clear log search",()->{logQuery="";render(false);});
            } else {
                button(destination,"Search log",()->{
                    EditText search=new EditText(this);search.setSingleLine();search.setText(logQuery);
                    new AlertDialog.Builder(this).setTitle("Search game log").setView(search)
                        .setNegativeButton("Clear",(d,w)->{logQuery="";render(false);})
                        .setPositiveButton("Search",(d,w)->{logQuery=search.getText().toString().trim();render(false);}).show();
                });
            }
            for(JSONObject event:events){
                String desc=event.optString("description");
                if(!logQuery.isEmpty() && !desc.toLowerCase(Locale.ROOT).contains(logQuery.toLowerCase(Locale.ROOT))) continue;
                long seconds=event.optLong("gameClockMillis")/1000;
                label(destination,"Period "+event.optInt("half")+" · "+
                    String.format(Locale.ROOT,"%d:%02d",seconds/60,seconds%60)+" · "+
                    desc,15,INK,false);
            }
        });
    }

    private void shareStatsCsv(JSONObject stats){
        try{
            var players=objects(stats,"players");
            JSONArray keys=stats.optJSONArray("statNames");
            JSONArray names=stats.optJSONArray("statLabels");
            if(players.isEmpty()||keys==null||names==null)return;
            StringBuilder csv=new StringBuilder("Player,Number,Team");
            for(int i=0;i<Math.min(keys.length(),names.length());i++) csv.append(",").append(names.optString(i));
            csv.append("\n");
            for(JSONObject p:players){
                csv.append(JSONObject.quote(p.optString("name"))).append(",")
                   .append(p.optString("number")).append(",")
                   .append(JSONObject.quote(p.optString("teamName")));
                for(int i=0;i<Math.min(keys.length(),names.length());i++) csv.append(",").append(p.optInt(keys.optString(i),0));
                csv.append("\n");
            }
            Intent send=new Intent(Intent.ACTION_SEND);
            send.setType("text/plain");
            send.putExtra(Intent.EXTRA_SUBJECT,"Tournament Player Stats");
            send.putExtra(Intent.EXTRA_TEXT,csv.toString());
            startActivity(Intent.createChooser(send,"Share Player Stats CSV"));
        }catch(Exception e){status("Export failed: "+e.getMessage());}
    }

    private void showPlayerTotals(){
        LinearLayout destination=content;
        label(destination,"Player stats",19,heading,true);
        if(organizer()){
            String selectedDivisionName=division.isEmpty()?"All divisions":byId("divisions",division).optString("name","Selected division");
            button(destination,"Division: "+selectedDivisionName+" ▾",this::chooseOrganizerDivision);
            label(destination,"Swipe left or right to change divisions.",13,MUTED,false);
        }
        evaluate("playerTotals("+JSONObject.quote(division)+","+JSONObject.quote(category)+")", stats -> {
            if(destination==content)showPlayerStats(destination,stats);
        });
    }

    private void showPlayerStats(LinearLayout destination,JSONObject stats){
        var players=objects(stats,"players");
        JSONArray keys=stats.optJSONArray("statNames");
        JSONArray names=stats.optJSONArray("statLabels");
        if(players.isEmpty() || keys==null || names==null){
            label(destination,"No player-attributed stats in the posted game reports.",15,MUTED,false);
            return;
        }
        button(destination,"Export stats CSV",()->shareStatsCsv(stats));
        for(JSONObject player:players){
            String number=player.optString("number");
            label(destination,(number.isBlank()?"":"#"+number+" ")+player.optString("name")+" · "+
                player.optString("teamName"),16,INK,true);
            var figures=new StringJoiner("  ·  ");
            for(int i=0;i<Math.min(keys.length(),names.length());i++){
                int amount=player.optInt(keys.optString(i));
                if(amount>0)figures.add(names.optString(i)+" "+amount);
            }
            label(destination,figures.length()==0?"No recorded totals":figures.toString(),14,MUTED,false);
        }
    }

    @Override public void onBackPressed(){
        if(!appUnlocked){finish();return;}
        if(profilePage&&!section.equals("Profile")){if(organizer())navigate("Tournament Log");else page("Profile");}
        else if(organizer()&&profilePage){navigate("Tournament Log");}
        else if(!selectedGame.isEmpty()){selectedGame="";render(false);}
        else if(!selectedRosterTeam.isEmpty()){selectedRosterTeam="";render(false);}
        else if(organizer()&&!tab.equals("Tournament Log")){tab="Tournament Log";render(false);}
        else if(organizer())finish();
        else if(!tab.equals("Scores")){tab="Scores";render(false);}
        else finish();
    }

    private void migrateLegacyPasscode(){
        var prefs=securePrefs();
        String legacy=prefs.getString("app_passcode","").trim();
        if(!legacy.isEmpty()&&prefs.getString("auth_password_hash","").isEmpty()){
            try{
                byte[] salt=PasswordAuth.newSalt();
                byte[] hash=PasswordAuth.hash(legacy,salt);
                prefs.edit()
                    .putString("auth_password_salt",android.util.Base64.encodeToString(salt,android.util.Base64.NO_WRAP))
                    .putString("auth_password_hash",android.util.Base64.encodeToString(hash,android.util.Base64.NO_WRAP))
                    .remove("app_passcode").apply();
            }catch(Exception ignored){prefs.edit().remove("app_passcode").apply();}
        }
    }

    private void checkPasscodeOnLaunch(){
        if(appUnlocked)return;
        showLoginScreen();
    }

    private static final class LoginControl {
        final View view;
        final float x,y,width,height;

        LoginControl(View view,float x,float y,float width,float height){
            this.view=view;this.x=x;this.y=y;this.width=width;this.height=height;
        }
    }

    private void addLoginControl(FrameLayout page,List<LoginControl> controls,View view,float x,float y,float width,float height){
        controls.add(new LoginControl(view,x,y,width,height));
        page.addView(view,new FrameLayout.LayoutParams(1,1));
    }

    private void layoutLoginControls(FrameLayout page,List<LoginControl> controls){
        int width=page.getWidth(),height=page.getHeight();
        if(width==0||height==0)return;
        float scale=Math.max(width/768f,height/1396f);
        float left=(width-768*scale)/2f,top=(height-1396*scale)/2f;
        for(LoginControl control:controls){
            FrameLayout.LayoutParams params=new FrameLayout.LayoutParams(
                Math.round(control.width*scale),Math.round(control.height*scale));
            params.leftMargin=Math.round(left+control.x*scale);
            params.topMargin=Math.round(top+control.y*scale);
            page.updateViewLayout(control.view,params);
        }
    }

    private int loginArtwork(){
        return organizer()?R.drawable.login_background_organizer:
            coach()?R.drawable.login_background_coach:R.drawable.login_background_player;
    }

    private void chooseProfilePhoto(){
        var intent=new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        intent.setType("image/*");
        startActivityForResult(intent,3);
    }

    private void showLoginScreen(){
        FrameLayout page=new FrameLayout(this);
        page.setBackgroundColor(Color.BLACK);
        ImageView artwork=new ImageView(this);
        artwork.setImageResource(loginArtwork());
        artwork.setScaleType(ImageView.ScaleType.CENTER_CROP);
        page.addView(artwork,new FrameLayout.LayoutParams(-1,-1));
        List<LoginControl> controls=new ArrayList<>();
        loginPassword=new EditText(this);loginPassword.setSingleLine();loginPassword.setHint("Enter Password");
        loginPassword.setTextColor(Color.WHITE);loginPassword.setHintTextColor(0xffdedede);
        loginPassword.setTypeface(Typeface.DEFAULT);loginPassword.setTextSize(20);loginPassword.setGravity(Gravity.CENTER_VERTICAL);
        loginPassword.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_PASSWORD);
        loginPassword.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_GO);
        loginPassword.setPadding(dp(12),0,dp(8),0);
        loginPassword.setBackground(surface(0xff050505,Color.TRANSPARENT,dp(4)));
        addLoginControl(page,controls,loginPassword,178,758,394,78);
        loginPassword.setOnEditorActionListener((view,action,event)->{
            if(action==android.view.inputmethod.EditorInfo.IME_ACTION_GO){attemptLogin(loginPassword.getText().toString());return true;}
            return false;
        });

        View eye=new View(this);
        eye.setContentDescription("Show password");
        eye.setFocusable(true);
        eye.setOnClickListener(v->{
            boolean hidden=loginPassword.getTransformationMethod() instanceof PasswordTransformationMethod;
            loginPassword.setTransformationMethod(hidden?HideReturnsTransformationMethod.getInstance():PasswordTransformationMethod.getInstance());
            v.setContentDescription(hidden?"Hide password":"Show password");loginPassword.setSelection(loginPassword.length());
        });
        addLoginControl(page,controls,eye,571,750,115,96);

        Button login=new Button(this);login.setText("");login.setAllCaps(false);login.setBackgroundColor(Color.TRANSPARENT);
        login.setMinWidth(0);login.setMinHeight(0);login.setPadding(0,0,0,0);login.setContentDescription("Login");
        addLoginControl(page,controls,login,118,873,532,100);
        login.setOnClickListener(v->attemptLogin(loginPassword.getText().toString()));

        View forgot=new View(this);forgot.setContentDescription("Forgot Password");
        forgot.setOnClickListener(v->forgotPasswordDialog());
        addLoginControl(page,controls,forgot,222,988,324,62);

        if(!organizer()){
            String profileName=getPreferences(0).getString("profile:name","");
            Button profileAction=new Button(this);
            profileAction.setText(profileName.isEmpty()?"Create New Profile":"Switch or Create Profile");
            profileAction.setTextColor(0xffffd000);profileAction.setTextSize(14);profileAction.setAllCaps(false);
            profileAction.setBackgroundColor(Color.TRANSPARENT);profileAction.setPadding(0,0,0,0);
            profileAction.setOnClickListener(v->{if(profileName.isEmpty())createNewProfileDialog();else profileSelectorDialog();});
            addLoginControl(page,controls,profileAction,145,1045,478,58);
        }

        portrait=new ImageView(this);
        portrait.setScaleType(ImageView.ScaleType.CENTER_CROP);
        portrait.setContentDescription("Profile photo");
        portrait.setOutlineProvider(new ViewOutlineProvider(){
            @Override public void getOutline(View view,Outline outline){outline.setOval(0,0,view.getWidth(),view.getHeight());}
        });
        portrait.setClipToOutline(true);
        portrait.setVisibility(View.GONE);
        addLoginControl(page,controls,portrait,264,345,230,230);
        String photo=getPreferences(0).getString("profile:photoUri","");
        if(!photo.isEmpty())try{displayPhoto(Uri.parse(photo));portrait.setVisibility(View.VISIBLE);}catch(Exception ignored){}
        View photoAction=new View(this);photoAction.setContentDescription("Choose profile photo");
        photoAction.setOnClickListener(v->chooseProfilePhoto());
        addLoginControl(page,controls,photoAction,432,525,100,100);
        page.addOnLayoutChangeListener((view,left,top,right,bottom,oldLeft,oldTop,oldRight,oldBottom)->
            layoutLoginControls(page,controls));
        page.post(()->layoutLoginControls(page,controls));
        setContentView(page);
    }

    private void attemptLogin(String password){
        var prefs=securePrefs();
        String saltText=prefs.getString("auth_password_salt",""), hashText=prefs.getString("auth_password_hash","");
        if(saltText.isEmpty()||hashText.isEmpty()){setupPasswordDialog();return;}
        if(password.isEmpty()){notice("Enter your password");return;}
        io.execute(()->{
            try{
                byte[] salt=android.util.Base64.decode(saltText,android.util.Base64.NO_WRAP);
                byte[] hash=android.util.Base64.decode(hashText,android.util.Base64.NO_WRAP);
                boolean valid=PasswordAuth.verify(password,salt,hash);
                runOnUiThread(()->{
                    if(valid){appUnlocked=true;loginPassword.setText("");openHome();scan();}
                    else notice("Incorrect password");
                });
            }catch(Exception error){runOnUiThread(()->notice("Authentication failed"));}
        });
    }

    private void setupPasswordDialog(){
        LinearLayout form=new LinearLayout(this);form.setOrientation(LinearLayout.VERTICAL);form.setPadding(dp(20),0,dp(20),0);
        EditText password=new EditText(this);password.setHint("Create password");password.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_PASSWORD);
        EditText confirm=new EditText(this);confirm.setHint("Confirm password");confirm.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_PASSWORD);
        form.addView(password);form.addView(confirm);
        new AlertDialog.Builder(this).setTitle("Set Login Password").setView(form).setCancelable(false)
            .setPositiveButton("Save",(d,w)->{
                String value=password.getText().toString(), repeated=confirm.getText().toString();
                if(value.length()<6){notice("Use at least 6 characters");setupPasswordDialog();return;}
                if(!value.equals(repeated)){notice("Passwords do not match");setupPasswordDialog();return;}
                setPassword(value);appUnlocked=true;openHome();scan();
            }).show();
    }

    private void setPassword(String password){
        try{
            byte[] salt=PasswordAuth.newSalt(), hash=PasswordAuth.hash(password,salt);
            String recovery=PasswordAuth.newRecoveryCode();
            byte[] recoverySalt=PasswordAuth.newSalt(), recoveryHash=PasswordAuth.hash(PasswordAuth.normalizeRecoveryCode(recovery),recoverySalt);
            securePrefs().edit()
                .putString("auth_password_salt",android.util.Base64.encodeToString(salt,android.util.Base64.NO_WRAP))
                .putString("auth_password_hash",android.util.Base64.encodeToString(hash,android.util.Base64.NO_WRAP))
                .putString("auth_recovery_salt",android.util.Base64.encodeToString(recoverySalt,android.util.Base64.NO_WRAP))
                .putString("auth_recovery_hash",android.util.Base64.encodeToString(recoveryHash,android.util.Base64.NO_WRAP))
                .remove("app_passcode").apply();
            new AlertDialog.Builder(this).setTitle("Secure Recovery Code").setMessage(recovery+"\n\nSave this code securely. It can reset your password.").setCancelable(false)
                .setPositiveButton("Saved",null).show();
        }catch(Exception error){notice("Could not set password");}
    }

    private void forgotPasswordDialog(){
        LinearLayout form=new LinearLayout(this);form.setOrientation(LinearLayout.VERTICAL);form.setPadding(dp(20),0,dp(20),0);
        EditText code=new EditText(this);code.setHint("Recovery code");code.setAllCaps(true);
        EditText password=new EditText(this);password.setHint("New password");password.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_PASSWORD);
        EditText confirm=new EditText(this);confirm.setHint("Confirm password");confirm.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_PASSWORD);
        form.addView(code);form.addView(password);form.addView(confirm);
        new AlertDialog.Builder(this).setTitle("Password Recovery").setView(form).setNegativeButton("Cancel",null)
            .setPositiveButton("Reset",(d,w)->{
                String recovery=code.getText().toString().trim(), value=password.getText().toString(), repeated=confirm.getText().toString();
                if(value.length()<6){notice("Use at least 6 characters");return;}
                if(!value.equals(repeated)){notice("Passwords do not match");return;}
                var prefs=securePrefs();
                String saltText=prefs.getString("auth_recovery_salt",""), hashText=prefs.getString("auth_recovery_hash","");
                if(saltText.isEmpty()||hashText.isEmpty()){notice("No recovery code is configured");return;}
                io.execute(()->{try{
                    byte[] salt=android.util.Base64.decode(saltText,android.util.Base64.NO_WRAP), hash=android.util.Base64.decode(hashText,android.util.Base64.NO_WRAP);
                    if(!PasswordAuth.verify(PasswordAuth.normalizeRecoveryCode(recovery),salt,hash)){runOnUiThread(()->notice("Invalid recovery code"));return;}
                    runOnUiThread(()->setPassword(value));
                }catch(Exception error){runOnUiThread(()->notice("Recovery failed"));}});
            }).show();
    }

    private void saveCurrent(){
        var prefs=getPreferences(0);
        String id=prefs.getString("playerId","");
        if(id.isBlank())return;
        try{
            JSONArray list=new JSONArray(prefs.getString("savedProfilesList","[]"));
            JSONObject obj=new JSONObject().put("id",id);
            for(var entry:prefs.getAll().entrySet())if(entry.getKey().startsWith("profile:"))
                obj.put(entry.getKey().substring(8),entry.getValue());
            if(obj.optString("name").isBlank())obj.put("name",coach()?"Coach":"Player");
            int i=0;while(i<list.length()&&!id.equals(list.getJSONObject(i).optString("id")))i++;
            list.put(i,obj);prefs.edit().putString("savedProfilesList",list.toString()).apply();
        }catch(Exception e){status("Could not update profile list");}
    }
    private void profileSelectorDialog(){
        saveCurrent();
        var prefs=getPreferences(0);
        String profilesJson=prefs.getString("savedProfilesList","[]");
        List<JSONObject> profileList=new ArrayList<>();
        try{
            JSONArray arr=new JSONArray(profilesJson);
            for(int i=0;i<arr.length();i++) profileList.add(arr.getJSONObject(i));
        }catch(Exception ignored){}

        String[] items=new String[profileList.size()+1];
        for(int i=0;i<profileList.size();i++) items[i]=profileList.get(i).optString("name","Profile "+(i+1));
        items[profileList.size()]="+ Create New Profile";

        new AlertDialog.Builder(this).setTitle("Select Profile").setItems(items,(d,i)->{
            if(i==profileList.size()){
                createNewProfileDialog();
            } else {
                switchProfileObj(profileList.get(i));
            }
        }).show();
    }

    private void createNewProfileDialog(){
        LinearLayout form=new LinearLayout(this);form.setOrientation(LinearLayout.VERTICAL);form.setPadding(dp(20),0,dp(20),0);
        EditText nameEdit=new EditText(this);nameEdit.setSingleLine();nameEdit.setHint("Profile Name");form.addView(nameEdit);
        EditText teamEdit=new EditText(this);teamEdit.setSingleLine();teamEdit.setHint("Team Name / ID");form.addView(teamEdit);
        new AlertDialog.Builder(this).setTitle("Create New Profile").setView(form)
            .setNegativeButton("Cancel",null)
            .setPositiveButton("Create",(d,w)->{
                try{
                    String name=nameEdit.getText().toString().trim();
                    if(name.isEmpty())return;
                    JSONObject pObj=new JSONObject();
                    pObj.put("id",UUID.randomUUID().toString());
                    pObj.put("name",name);
                    pObj.put("team",teamEdit.getText().toString().trim());
                    var prefs=getPreferences(0);
                    JSONArray arr;
                    try{arr=new JSONArray(prefs.getString("savedProfilesList","[]"));}catch(Exception e){arr=new JSONArray();}
                    arr.put(pObj);
                    prefs.edit().putString("savedProfilesList",arr.toString()).apply();
                    switchProfileObj(pObj);
                }catch(Exception e){status(e.getMessage());}
            }).show();
    }

    private void switchProfileObj(JSONObject pObj){
        var editor=getPreferences(0).edit();
        for(String key:getPreferences(0).getAll().keySet())if(key.startsWith("profile:"))editor.remove(key);
        pObj.keys().forEachRemaining(key->{if(!key.equals("id"))editor.putString("profile:"+key,pObj.optString(key));});
        section="Profile";editingRoster=false;profilePage=true;selectedGame="";selectedRosterTeam="";
        if(pObj.has("id")) editor.putString("playerId",pObj.optString("id"));
        editor.apply();
        status("Switched to profile: "+pObj.optString("name"));
        render(false);
    }

    private Map<String,JSONObject> teamsLocal(){
        Map<String,JSONObject> teams=new LinkedHashMap<>();
        for(var t:objects(tournament,"teams"))teams.put(t.optString("id"),t);
        getPreferences(0).getAll().forEach((key,value)->{
            if(key.startsWith("club:"))try{teams.putIfAbsent(key.substring(5),new JSONObject(value.toString()));}catch(Exception ignored){}
        });
        return teams;
    }
    private void forwardCoachRoster(String raw){
        try{
            JSONObject payload=new JSONObject(raw.trim().replaceFirst("^\\uFEFF",""));
            JSONArray teams=payload.getJSONArray("teams");
            if(!"1.0".equals(payload.optString("version"))||teams.length()!=1)throw new JSONException("Choose one Coach roster file.");
            JSONObject team=teams.getJSONObject(0);
            JSONArray players=team.getJSONArray("roster");
            if(team.optString("id").isBlank()||team.optString("tournamentId").isBlank()||team.optString("divisionId").isBlank()||team.optString("categoryId").isBlank()||players.length()>15)
                throw new JSONException("Roster must identify a tournament, team, division and category and have at most 15 players.");
            if(tournament!=null&&!tournamentId().equals(team.optString("tournamentId")))throw new JSONException("Open the matching tournament before forwarding this roster.");
            StringBuilder list=new StringBuilder(team.optString("name")).append("\n");
            for(JSONObject member:objects(players))list.append("#").append(member.optString("number")).append(" ").append(member.optString("name")).append("\n");
            String filename="GameTime_"+team.optString("id").replaceAll("[^a-zA-Z0-9_-]","_")+"_Roster.json";
            new AlertDialog.Builder(this).setTitle("Review coach roster").setMessage(list.toString())
                .setNegativeButton("Cancel",null).setPositiveButton("Forward to Builder / Manager",(d,w)->sendJsonFile(raw,filename,"Forward roster to organizer software"))
                .setNeutralButton("Save roster file",(d,w)->{
                    pendingPlayerJson=raw;
                    try{startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("application/json").putExtra(Intent.EXTRA_TITLE,filename),SAVE_PLAYER);}
                    catch(Exception e){pendingPlayerJson=null;notice("Unable to open file saver");}
                }).show();
        }catch(Exception error){notice("Roster not forwarded: "+error.getMessage());}
    }

    private void preview(String raw){
        if(organizer()){forwardCoachRoster(raw);return;}
        try{
            JSONArray existing=new JSONArray();
            for(String id:teamsLocal().keySet())existing.put(new JSONObject().put("id",id).put("roster",getTeamRoster(id)));
            String bound=lock();
            evaluate("rosterPreview("+JSONObject.quote(raw)+","+existing+","+JSONObject.quote(bound)+")",result->{
                var clubs=objects(result,"teams");
                if(coach()&&clubs.size()>1){
                    String[] names=clubs.stream().map(t->t.optString("name")).toArray(String[]::new);
                    new AlertDialog.Builder(this).setTitle("Choose assigned team").setItems(names,(d,i)->{
                        try{preview(new JSONObject().put("id",clubs.get(i).getString("id")).put("name",names[i]).put("logoUrl",clubs.get(i).optString("logoUrl")).put("roster",clubs.get(i).getJSONArray("roster")).toString());}catch(Exception e){notice(e.getMessage());}
                    }).show();return;
                }
                StringBuilder list=new StringBuilder();int count=0;
                for(var t:clubs){
                    list.append(t.optString("name")).append(" · ").append(t.optString("id")).append(" · Final roster\n");
                    for(var p:objects(t,"roster")){
                        count++;
                        list.append("#").append(p.optString("number",p.optString("jerseyNumber","–"))).append("  ").append(p.optString("name")).append(" · ").append(p.optString("id")).append("\n");
                    }
                }
                String summary=count+" new · "+result.optInt("skipped")+" duplicates skipped";
                if(count==0&&clubs.stream().allMatch(t->getPreferences(0).contains("roster:"+t.optString("id")))){notice(summary);return;}
                new AlertDialog.Builder(this).setTitle("Import roster").setMessage(summary+"\n\n"+list+(coach()&&bound.isEmpty()?"\nThis will bind your coach profile to this team.":""))
                    .setNegativeButton("Cancel",null).setPositiveButton("Import",(d,w)->{
                        if(!bound.equals(lock())){notice("Team changed. Reopen import.");return;}
                        var edit=getPreferences(0).edit();
                        for(var t:clubs){
                            String id=t.optString("id");
                            JSONArray baseline=new JSONArray();
                            for(var old:objects(existing))if(old.optString("id").equals(id))baseline=old.optJSONArray("roster");
                            if(!baseline.toString().equals(getTeamRoster(id).toString())){notice("Roster changed. Preview again.");return;}
                            edit.putString("roster:"+id,t.remove("roster").toString());t.remove("added");
                            edit.putString("club:"+id,t.toString());
                            if(coach()&&bound.isEmpty())edit.putString("profile:teamId",id).putString("profile:team",t.optString("name"));
                        }
                        if(edit.commit()){page("Rosters");notice("Roster saved · "+summary);}else notice("Could not save roster");
                    }).show();
            });
        }catch(Exception e){notice(e.getMessage());}
    }
    private void rosters(){
        label(content,"Team rosters",23,INK,true);
        if(coach()&&lock().isEmpty()&&tournament!=null){rosterManagement();return;}
        boolean found=false;
        for(var t:teamsLocal().values()){
            if(coach()&&!lock().equals(t.optString("id")))continue;
            found=true;teamRoster(t);
        }
        if(!found)label(content,"Choose ☰ › Rosters › Import roster to open a Game Time team file.",16,MUTED,false);
    }
    private String core(JSONObject p){
        return p.optString("corePlayerId",p.optString("permanentPlayerId",p.optString("playerId",p.optString("id")))).replaceFirst("_[0-9]+$","");
    }
    private void playerDetails(JSONObject p,JSONObject t){
        StringBuilder info=new StringBuilder(t.optString("name"));
        for(String k:new String[]{"id","playerId","number","jerseyNumber","division","category","primaryPosition","secondaryPosition","bio"})
            if(!p.optString(k).isBlank())info.append("\n").append(k).append("  ·  ").append(p.optString(k));
        var dialog=new AlertDialog.Builder(this).setTitle(p.optString("name")).setMessage(info).setNegativeButton("Close",null);
        if(!coach())dialog.setPositiveButton("Open profile",(d,w)->{
            saveCurrent();
            try{
                String id=core(p);
                var prefs=getPreferences(0);
                for(var old:objects(new JSONArray(prefs.getString("savedProfilesList","[]"))))
                    if(old.optString("id").equals(id)){switchProfileObj(old);return;}
                JSONObject profile=new JSONObject().put("id",id).put("team",t.optString("name")).put("teamId",t.optString("id"));
                for(String k:new String[]{"name","number","division","category","primaryPosition","secondaryPosition","bio","league"})if(p.has(k))profile.put(k,p.optString(k));
                profile.put("number",p.optString("number",p.optString("jerseyNumber","")));
                switchProfileObj(profile);saveCurrent();
            }catch(Exception e){notice(e.getMessage());}
        });
        dialog.show();
    }
    private LinearLayout panel(int color){
        LinearLayout box=new LinearLayout(this);box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(16),dp(12),dp(16),dp(12));box.setBackground(surface(color,color,14));
        var lp=new LinearLayout.LayoutParams(-1,-2);lp.setMargins(0,dp(8),0,dp(2));content.addView(box,lp);return box;
    }
    private static final int SAVE_PLAYER=71;
    private String pendingPlayerJson;

    private void sharePlayerProfile(String identity){
        if(coach())return;
        var prefs=getPreferences(0);
        String name=prefs.getString("profile:name","").trim();
        if(name.isEmpty()||identity.isBlank()){notice("Save your player name first.");page("Edit profile");return;}
        try{
            String core=identity.replaceFirst("_[0-9]+$","");
            JSONObject profile=new JSONObject().put("type","gameTimePlayerProfile").put("version",1)
                .put("id",identity).put("corePlayerId",core).put("permanentPlayerId",core);
            ScrollView scrollPreview=new ScrollView(this);
            LinearLayout box=new LinearLayout(this);
            box.setOrientation(LinearLayout.VERTICAL);
            box.setPadding(dp(22),dp(10),dp(22),dp(12));
            scrollPreview.addView(box);
            label(box,name,22,INK,true);
            label(box,"Permanent ID · "+core,14,MUTED,false);
            if(!core.equals(identity))label(box,"Player ID · "+identity,14,MUTED,false);
            String[][] fields={{"number","Jersey"},{"division","Division"},{"category","Age category"},
                {"primaryPosition","Primary position"},{"secondaryPosition","Secondary position"},
                {"team","Team"},{"teamId","Team ID"},{"league","League"},{"bio","Description"}};
            profile.put("name",name);
            for(String[] field:fields){
                String value=prefs.getString("profile:"+field[0],"").trim();
                if(value.isEmpty()&&field[0].equals("teamId"))continue;
                profile.put(field[0],value);
                if(!value.isEmpty())label(box,field[1]+" · "+value,15,INK,false);
            }
            label(box,"Only these saved details are shared. Your photo stays on this device.",13,MUTED,false);
            String json=profile.toString(2);
            String fileName="GameTime_Player_"+name.substring(0,Math.min(80,name.length())).replaceAll("[^a-zA-Z0-9_-]+","_")+".json";
            new AlertDialog.Builder(this).setTitle("Send Profile to Coach").setView(scrollPreview)
                .setPositiveButton("Send to Coach",(d,w)->sendPlayerFile(json,fileName))
                .setNeutralButton("Save Profile File",(d,w)->{
                    pendingPlayerJson=json;
                    try{startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT)
                        .addCategory(Intent.CATEGORY_OPENABLE).setType("application/json")
                        .putExtra(Intent.EXTRA_TITLE,fileName),SAVE_PLAYER);}
                    catch(Exception e){pendingPlayerJson=null;notice("Unable to open file saver");}
                }).setNegativeButton("Cancel",null).show();
        }catch(Exception e){notice("Profile unavailable · "+e.getMessage());}
    }

    private void sendPlayerFile(String json,String fileName){
        sendJsonFile(json,fileName,"Send profile to coach");
    }
    private void sendJsonFile(String json,String fileName,String chooserTitle){
        try{
            File dir=new File(getCacheDir(),"profiles/"+UUID.randomUUID());
            if(!dir.mkdirs())throw new IOException("Cannot create attachment");
            File file=new File(dir,fileName);
            try(FileOutputStream out=new FileOutputStream(file)){
                out.write(json.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            }
            Uri uri=FileProvider.getUriForFile(this,getPackageName()+".fileprovider",file);
            Intent send=new Intent(Intent.ACTION_SEND).setType("application/json");
            send.putExtra(Intent.EXTRA_STREAM,uri);
            send.setClipData(android.content.ClipData.newUri(getContentResolver(),fileName,uri));
            send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(Intent.createChooser(send,chooserTitle));
        }catch(Exception e){notice("Send failed · "+e.getMessage());}
    }

    private void dashboard(){
        var prefs=getPreferences(0);
        String id=prefs.getString("playerId","");
        if(id.isEmpty()){id=UUID.randomUUID().toString();prefs.edit().putString("playerId",id).apply();}
        final String identity=id;
        String root=id.replaceFirst("_[0-9]+$","");
        String team=prefs.getString("profile:team",""),tid=prefs.getString("profile:teamId","");
        JSONArray aliases=new JSONArray(),history=new JSONArray();
        var teams=teamsLocal();
        Set<String> memberships=new LinkedHashSet<>();
        for(var t:teams.values()){
            String key=t.optString("id");
            if(tid.isBlank()&&!team.isBlank()&&team.equalsIgnoreCase(t.optString("name")))tid=key;
            if(coach())continue;
            for(var member:objects(getTeamRoster(key)))if(core(member).equals(root)){
                memberships.add(t.optString("name")+"  ·  "+member.optString("id"));
                if(tid.isBlank()&&team.isBlank()){team=t.optString("name");tid=key;}
                try{aliases.put(new JSONObject().put("team",key).put("id",member.optString("id")));}catch(Exception ignored){}
            }
        }
        if(section.equals("Profile")){
            var hero=panel(CARD);
            label(hero,coach()?"COACH   /   TEAM PROFILE":"PLAYER   /   ATHLETE PROFILE",12,DEFAULT_ACCENT,true);
            LinearLayout line=new LinearLayout(this);line.setGravity(Gravity.CENTER_VERTICAL);hero.addView(line);
            portrait=new ImageView(this);portrait.setScaleType(ImageView.ScaleType.CENTER_CROP);
            portrait.setBackground(surface(0xff374141,0xff52605c,12));portrait.setImageResource(android.R.drawable.ic_menu_myplaces);
            line.addView(portrait,new LinearLayout.LayoutParams(dp(80),dp(88)));
            String uri=prefs.getString("profile:photoUri","");
            if(!uri.isEmpty())try{displayPhoto(Uri.parse(uri));}catch(Exception ignored){}
            var bio=new LinearLayout(this);bio.setOrientation(LinearLayout.VERTICAL);bio.setPadding(dp(12),0,0,0);
            line.addView(bio,new LinearLayout.LayoutParams(0,-2,1));
            String name=prefs.getString("profile:name",""),num=prefs.getString("profile:number","");
            label(bio,(num.isBlank()?"":"#"+num+"  ")+(name.isBlank()?(coach()?"Coach":"Player"):name),22,Color.WHITE,true);
            StringJoiner meta=new StringJoiner(" · ");
            for(String key:new String[]{"division","category","primaryPosition","secondaryPosition","league"}){
                String value=prefs.getString("profile:"+key,"");if(!value.isBlank())meta.add(value);
            }
            label(bio,meta.toString(),14,CARD_MUTED,false);
            var club=new LinearLayout(this);club.setGravity(Gravity.CENTER_VERTICAL);hero.addView(club);
            teamLogo(club,tid);label(club,team.isBlank()?"No team selected":team,17,WINNER,true);
            String about=prefs.getString("profile:bio","");
            if(!about.isBlank())label(hero,about,15,Color.WHITE,false);
            if(name.isBlank())label(hero,"Use ☰ to edit your profile or import a roster.",14,CARD_MUTED,false);
            if(!coach()){
                button(hero,"Send Profile to Coach",()->sharePlayerProfile(identity));
                var btn=(Button)hero.getChildAt(hero.getChildCount()-1);
                btn.setBackgroundTintList(ColorStateList.valueOf(accent));
                btn.setTextColor(accentInk);
            }
            label(hero,"ID  "+id,11,CARD_MUTED,false);
        }else label(content,section,22,INK,true);
        if(coach()){
            if(teams.containsKey(tid))teamRoster(teams.get(tid));
            else label(content,"Open Rosters to select or import your team.",16,MUTED,false);
            return;
        }
        if(section.equals("My Teams")||section.equals("Profile"))
            for(String member:memberships)label(content,member,14,heading,true);
        if(!ready)return;
        prefs.getAll().forEach((key,value)->{
            if(key.startsWith("games:"))try{history.put(new JSONObject(value.toString()));}catch(Exception ignored){}
        });
        var target=content;
        evaluate("careerView("+history+","+JSONObject.quote(root)+","+JSONObject.quote(section)+","+aliases+")",result->{
            if(content!=target)return;
            String previous="";
            for(var group:objects(result,"groups")){
                String title=group.optString("section");
                if(!previous.equals(title)){label(content,title,19,heading,true);previous=title;}
                var card=panel(Color.WHITE);
                label(card,group.optString("title"),16,INK,true);
                label(card,group.optString("summary"),18,heading,true);
                label(card,group.optString("source"),12,MUTED,false);
            }
            if(section.equals("Profile")&&objects(result,"groups").stream().noneMatch(g->g.optString("section").equals("Current season"))){label(content,"Current season",19,heading,true);label(content,"No season identified in the available reports.",15,MUTED,false);}
            if(previous.isEmpty()){
                label(content,"Career statistics",19,heading,true);
                label(content,"No Game Time reports match this player ID yet.",15,MUTED,false);
            }
        });
    }

    private void rosterManagement(){
        if(coach()){
            var prefs=getPreferences(0);
            String savedTeam=prefs.getString("profile:team","").trim();
            String savedTeamId=prefs.getString("profile:teamId","").trim();
            JSONObject coachTeam=null;
            if(!savedTeamId.isEmpty()){
                coachTeam=byId("teams",savedTeamId);
            }
            if((coachTeam==null || !coachTeam.has("id")) && !savedTeam.isEmpty()){
                for(JSONObject t:objects(tournament,"teams")){
                    if(t.optString("name").equalsIgnoreCase(savedTeam)){
                        coachTeam=t;
                        prefs.edit().putString("profile:teamId",t.optString("id")).apply();
                        break;
                    }
                }
            }
            if(coachTeam!=null && coachTeam.has("id")){
                selectedRosterTeam=coachTeam.optString("id");
                label(content,"🔒 Coach Roster Lock · Team: "+coachTeam.optString("name")+" (ID: "+selectedRosterTeam+")",18,heading,true);
                teamRoster(coachTeam);
                return;
            } else {
                label(content,"Coach Team Binding",20,heading,true);
                label(content,"Select your assigned team from the tournament to lock your coach roster:",15,MUTED,false);
                for(JSONObject t:objects(tournament,"teams")){
                    button(content,"Bind to "+t.optString("name"),()->{
                        prefs.edit().putString("profile:team",t.optString("name")).putString("profile:teamId",t.optString("id")).apply();
                        status("Coach profile locked to team: "+t.optString("name"));
                        render(false);
                    });
                }
                return;
            }
        }
        if(!selectedRosterTeam.isEmpty()){
            teamRoster(byId("teams",selectedRosterTeam));
            return;
        }
        label(content,"Team Rosters",20,heading,true);
        List<JSONObject> teams=objects(tournament,"teams");
        if(teams.isEmpty()){
            label(content,"No teams found in tournament.",16,MUTED,false);
            return;
        }
        for(JSONObject team:teams){
            var teamRow=new LinearLayout(this);
            teamRow.setGravity(Gravity.CENTER_VERTICAL);
            content.addView(teamRow);
            teamLogo(teamRow,team.optString("id"));
            label(teamRow,team.optString("name","Team"),16,INK,true);
            button(content,"Manage Roster",()->{selectedRosterTeam=team.optString("id");render(false);});
            var btn=(Button)content.getChildAt(content.getChildCount()-1);
            btn.setLayoutParams(new LinearLayout.LayoutParams(-2,-2));
            btn.setBackgroundTintList(ColorStateList.valueOf(0xff373e3e));
            btn.setTextColor(Color.WHITE);
        }
    }

    private JSONArray getTeamRoster(String teamId){
        var prefs=getPreferences(0);
        String saved=prefs.getString("roster:"+teamId,"");
        if(!saved.isEmpty()){
            try{return new JSONArray(saved);}catch(Exception ignored){}
        }
        JSONObject team=byId("teams",teamId);
        return team.optJSONArray("roster")!=null?team.optJSONArray("roster"):new JSONArray();
    }

    private void saveTeamRoster(String teamId,JSONArray roster){
        getPreferences(0).edit().putString("roster:"+teamId,roster.toString()).apply();
    }

    private void teamRoster(JSONObject team){
        if(!team.has("id")){label(content,"Team not found.",16,MUTED,false);return;}
        String teamId=team.optString("id");
        JSONArray roster=getTeamRoster(teamId);

        LinearLayout header=panel(CARD);
        var titleRow=new LinearLayout(this);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);
        header.addView(titleRow);
        teamLogo(titleRow,teamId);
        var meta=new LinearLayout(this);
        meta.setOrientation(LinearLayout.VERTICAL);
        titleRow.addView(meta,new LinearLayout.LayoutParams(0,-2,1));
        label(meta,team.optString("name","Team"),20,Color.WHITE,true);
        StringJoiner sub=new StringJoiner(" · ");
        if(team.has("season")&&!team.optString("season").isBlank())sub.add(team.optString("season"));
        if(team.has("division")&&!team.optString("division").isBlank())sub.add(team.optString("division"));
        if(team.has("category")&&!team.optString("category").isBlank())sub.add(team.optString("category"));
        label(meta,sub.length()>0?sub.toString():"Team Roster",13,CARD_MUTED,false);
        if(team.has("coach")&&!team.optString("coach").isBlank())label(header,"Head Coach: "+team.optString("coach"),13,DEFAULT_ACCENT,false);
        label(header,"Total Players: "+roster.length(),13,WINNER,true);

        if(coach()&&editingRoster){
            LinearLayout actions=row(content);
            button(actions,"+ Add Player",()->{
                new AlertDialog.Builder(this)
                    .setTitle("Add Player to Roster")
                    .setItems(new String[]{"Import Player Profile", "Enter Player Manually", "Select Existing Player"}, (d, index) -> {
                        if (index == 0) {
                            Intent pick = new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*").addCategory(Intent.CATEGORY_OPENABLE);
                            startActivityForResult(pick, 6);
                        } else if (index == 1) {
                            editPlayer(teamId, -1, null);
                        } else {
                            selectExistingSavedPlayerDialog(teamId);
                        }
                    }).show();
            });
            button(actions,"Import Player Profile",()->{
                Intent pick=new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*").addCategory(Intent.CATEGORY_OPENABLE);
                startActivityForResult(pick,6);
            });
        }

        if(roster.length()==0){
            label(content,"No players on roster yet.",15,MUTED,false);
            return;
        }
        for(int i=0;i<roster.length();i++){
            JSONObject player=roster.optJSONObject(i);
            if(player==null)continue;
            final int index=i;
            var pRow=new LinearLayout(this);
            pRow.setOrientation(LinearLayout.HORIZONTAL);
            pRow.setGravity(Gravity.CENTER_VERTICAL);
            pRow.setPadding(dp(12),dp(10),dp(12),dp(10));
            pRow.setBackground(surface(CARD,0xff51594f,8));
            var spacing=new LinearLayout.LayoutParams(-1,-2);
            spacing.setMargins(0,dp(4),0,dp(4));
            content.addView(pRow,spacing);

            ImageView pAvatar=new ImageView(this);
            pAvatar.setScaleType(ImageView.ScaleType.CENTER_CROP);
            pAvatar.setImageResource(android.R.drawable.ic_menu_myplaces);
            pAvatar.setBackground(surface(0xff374141,0xff52605c,8));
            pRow.addView(pAvatar,new LinearLayout.LayoutParams(dp(44),dp(44)));

            var pMeta=new LinearLayout(this);
            pMeta.setOrientation(LinearLayout.VERTICAL);
            pMeta.setPadding(dp(12),0,0,0);
            pRow.addView(pMeta,new LinearLayout.LayoutParams(0,-2,1));

            String numStr=player.optString("number",player.optString("jerseyNumber",""));
            label(pMeta,(numStr.isBlank()?"":"#"+numStr+"  ")+player.optString("name","Player"),16,Color.WHITE,true);
            String posStr=player.optString("primaryPosition",player.optString("position",""));
            if(!posStr.isBlank())label(pMeta,"Position: "+posStr,13,CARD_MUTED,false);

            pRow.setOnClickListener(v->playerDetails(player,team));

            if(editingRoster){
                LinearLayout pActions=row(pRow);
                button(pActions,"Edit",()->editPlayer(teamId,index,player));
                button(pActions,"Remove",()->{
                    try{
                        JSONArray updated=new JSONArray();
                        for(int j=0;j<roster.length();j++){if(j!=index)updated.put(roster.get(j));}
                        saveTeamRoster(teamId,updated);
                        render(false);
                    }catch(Exception e){status(e.getMessage());}
                });
            }
        }
    }

    private void editPlayer(String teamId,int index,JSONObject existing){
        LinearLayout form=new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(dp(20),0,dp(20),0);
        EditText nameEdit=new EditText(this);nameEdit.setSingleLine();nameEdit.setHint("Player Name");
        if(existing!=null)nameEdit.setText(existing.optString("name"));
        form.addView(nameEdit);
        EditText numEdit=new EditText(this);numEdit.setSingleLine();numEdit.setInputType(InputType.TYPE_CLASS_NUMBER);numEdit.setHint("Jersey Number");
        if(existing!=null)numEdit.setText(existing.optString("number",existing.optString("jerseyNumber")));
        form.addView(numEdit);
        EditText posEdit=new EditText(this);posEdit.setSingleLine();posEdit.setHint("Position");
        if(existing!=null)posEdit.setText(existing.optString("primaryPosition",existing.optString("position")));
        form.addView(posEdit);

        new AlertDialog.Builder(this).setTitle(existing==null?"Add Player":"Edit Player")
            .setView(form).setNegativeButton("Cancel",null)
            .setPositiveButton("Save",(d,w)->{
                try{
                    String name=nameEdit.getText().toString().trim();
                    String num=numEdit.getText().toString().trim();
                    String pos=posEdit.getText().toString().trim();
                    if(name.isEmpty())return;
                    JSONArray roster=getTeamRoster(teamId);
                    if(!num.isEmpty()){
                        for(int j=0;j<roster.length();j++){
                            if(j==index)continue;
                            JSONObject other=roster.optJSONObject(j);
                            if(other!=null && num.equals(other.optString("number",other.optString("jerseyNumber")))){
                                status("Note: Jersey #"+num+" is already used by "+other.optString("name","another player"));
                            }
                        }
                    }
                    JSONObject player=existing!=null?existing:new JSONObject();
                    player.put("name",name);
                    player.put("number",num);
                    player.put("position",pos);
                    player.put("primaryPosition",pos);
                    if(!player.has("id"))player.put("id",UUID.randomUUID().toString());

                    JSONArray updated=new JSONArray();
                    if(index<0){
                        for(int j=0;j<roster.length();j++)updated.put(roster.get(j));
                        updated.put(player);
                    } else {
                        for(int j=0;j<roster.length();j++){
                            if(j==index)updated.put(player);
                            else updated.put(roster.get(j));
                        }
                    }
                    saveTeamRoster(teamId,updated);
                    render(false);
                }catch(Exception e){status(e.getMessage());}
            }).show();
    }

    private void createRosterForm(){
        label(content,"Create New Roster",22,INK,true);
        var prefs=getPreferences(0);
        String savedCoach=prefs.getString("profile:name","");

        label(content,"Team Name",14,INK,true);
        EditText nameEdit=new EditText(this);nameEdit.setSingleLine();content.addView(nameEdit);

        label(content,"Team Logo URL",14,INK,true);
        EditText logoEdit=new EditText(this);logoEdit.setSingleLine();logoEdit.setHint("https:// or data:image/...");content.addView(logoEdit);

        label(content,"League",14,INK,true);
        EditText leagueEdit=new EditText(this);leagueEdit.setSingleLine();content.addView(leagueEdit);

        label(content,"Season",14,INK,true);
        EditText seasonEdit=new EditText(this);seasonEdit.setSingleLine();content.addView(seasonEdit);

        label(content,"Division",14,INK,true);
        EditText divEdit=new EditText(this);divEdit.setSingleLine();content.addView(divEdit);

        label(content,"Age Category",14,INK,true);
        EditText catEdit=new EditText(this);catEdit.setSingleLine();catEdit.setHint("e.g. U10, Adult, Open");content.addView(catEdit);

        label(content,"Coach Name",14,INK,true);
        EditText coachEdit=new EditText(this);coachEdit.setSingleLine();coachEdit.setText(savedCoach);content.addView(coachEdit);

        label(content,"Assistant Coach (optional)",14,INK,true);
        EditText asstEdit=new EditText(this);asstEdit.setSingleLine();content.addView(asstEdit);

        button(content,"Create & Save Roster",()->{
            String name=nameEdit.getText().toString().trim();
            if(name.isEmpty()){notice("Team name is required");return;}
            try{
                String teamId="team_"+UUID.randomUUID().toString();
                JSONObject team=new JSONObject();
                team.put("id",teamId);
                team.put("name",name);
                team.put("logoUrl",logoEdit.getText().toString().trim());
                team.put("league",leagueEdit.getText().toString().trim());
                team.put("season",seasonEdit.getText().toString().trim());
                team.put("division",divEdit.getText().toString().trim());
                team.put("category",catEdit.getText().toString().trim());
                team.put("coach",coachEdit.getText().toString().trim());
                team.put("assistantCoach",asstEdit.getText().toString().trim());
                team.put("roster",new JSONArray());

                getPreferences(0).edit()
                    .putString("club:"+teamId,team.toString())
                    .putString("roster:"+teamId,"[]")
                    .putString("profile:team",name)
                    .putString("profile:teamId",teamId)
                    .apply();

                selectedRosterTeam=teamId;
                editingRoster=true;
                section="Rosters";
                notice("Roster created for "+name);
                render(false);
            }catch(Exception e){notice(e.getMessage());}
        });
    }

    private void selectTeamAndSend(){
        var teams=teamsLocal();
        if(teams.isEmpty()){notice("No saved rosters found. Create a roster first.");return;}
        if(teams.size()==1||!lock().isEmpty()){
            String id=!lock().isEmpty()?lock():teams.keySet().iterator().next();
            sendRosterPreview(id);
            return;
        }
        String[] names=teams.values().stream().map(t->t.optString("name","Team")).toArray(String[]::new);
        String[] ids=teams.keySet().toArray(new String[0]);
        new AlertDialog.Builder(this).setTitle("Select Roster to Send").setItems(names,(d,i)->sendRosterPreview(ids[i])).show();
    }

    private JSONObject rosterPayload(JSONObject team, JSONArray roster) throws JSONException {
        String id=team.optString("id");
        if(coach()&&!id.equals(lock()))throw new JSONException("Wrong assigned team");
        if(roster.length()>15)throw new JSONException("Maximum 15 players per tournament roster");
        JSONObject exported=new JSONObject(team.toString()).put("roster",roster);
        var prefs=getPreferences(0);
        String coachId=prefs.getString("playerId","");
        if(coach()&&!coachId.isEmpty())exported.put("coachProfile",new JSONObject().put("id",coachId).put("teamId",id).put("name",prefs.getString("profile:name","")).put("league",prefs.getString("profile:league","")));
        return new JSONObject().put("version","1.0").put("teams",new JSONArray().put(exported));
    }

    private void sendRosterPreview(String teamId){
        JSONObject team=teamsLocal().get(teamId);
        if(team==null){notice("Team not found.");return;}
        JSONArray roster=getTeamRoster(teamId);
        StringBuilder previewMsg=new StringBuilder();
        previewMsg.append("Team: ").append(team.optString("name")).append("\n");
        if(team.has("season"))previewMsg.append("Season: ").append(team.optString("season")).append("\n");
        if(team.has("division"))previewMsg.append("Division: ").append(team.optString("division")).append("\n");
        if(team.has("category"))previewMsg.append("Category: ").append(team.optString("category")).append("\n");
        previewMsg.append("Players (").append(roster.length()).append("):\n");
        for(int i=0;i<roster.length();i++){
            JSONObject p=roster.optJSONObject(i);
            if(p!=null)previewMsg.append("  #").append(p.optString("number",p.optString("jerseyNumber","–"))).append(" ").append(p.optString("name")).append("\n");
        }
        new AlertDialog.Builder(this)
            .setTitle("Send Roster Preview")
            .setMessage(previewMsg.toString())
            .setNegativeButton("Cancel",null)
            .setPositiveButton("Send",(d,w)->{
                try{
                    JSONObject payload=rosterPayload(team,roster);

                    String safeName=team.optString("name","Team").replaceAll("[^a-zA-Z0-9_-]","_");
                    File cacheFile=new File(getCacheDir(),"GameTime_"+safeName+"_Roster.json");
                    try(FileOutputStream out=new FileOutputStream(cacheFile)){
                        out.write(payload.toString(2).getBytes(java.nio.charset.StandardCharsets.UTF_8));
                    }
                    Uri contentUri=FileProvider.getUriForFile(this,getPackageName()+".fileprovider",cacheFile);
                    Intent shareIntent=new Intent(Intent.ACTION_SEND);
                    shareIntent.setType("application/json");
                    shareIntent.putExtra(Intent.EXTRA_STREAM,contentUri);
                    shareIntent.putExtra(Intent.EXTRA_SUBJECT,"Game Time Roster - "+team.optString("name"));
                    shareIntent.putExtra(Intent.EXTRA_TEXT,"Game Time team roster file for "+team.optString("name"));
                    shareIntent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    startActivity(Intent.createChooser(shareIntent,"Send Roster"));
                }catch(Exception e){notice("Send failed: "+e.getMessage());}
            }).show();
    }

    private void selectTeamAndExport(){
        var teams=teamsLocal();
        if(teams.isEmpty()){notice("No saved rosters found. Create a roster first.");return;}
        if(teams.size()==1||!lock().isEmpty()){
            String id=!lock().isEmpty()?lock():teams.keySet().iterator().next();
            exportRosterSaf(id);
            return;
        }
        String[] names=teams.values().stream().map(t->t.optString("name","Team")).toArray(String[]::new);
        String[] ids=teams.keySet().toArray(new String[0]);
        new AlertDialog.Builder(this).setTitle("Select Roster to Export").setItems(names,(d,i)->exportRosterSaf(ids[i])).show();
    }

    private void exportRosterSaf(String teamId){
        JSONObject team=teamsLocal().get(teamId);
        if(team==null){notice("Team not found.");return;}
        pendingExportTeamId=teamId;
        String safeName=team.optString("name","Team").replaceAll("[^a-zA-Z0-9_-]","_");
        Intent intent=new Intent(Intent.ACTION_CREATE_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("application/json");
        intent.putExtra(Intent.EXTRA_TITLE,"GameTime_"+safeName+"_Roster.json");
        startActivityForResult(intent,5);
    }

    private void importPlayerProfileJson(String raw){
        try{
            JSONObject pObj=new JSONObject(raw.trim().replaceFirst("^\\uFEFF",""));
            String name=pObj.optString("name",pObj.optString("playerName",""));
            if(name.isEmpty()){notice("Invalid player profile JSON");return;}
            String targetTeamId=selectedRosterTeam.isEmpty()?lock():selectedRosterTeam;
            if(targetTeamId.isEmpty()){
                var teams=teamsLocal();
                if(teams.isEmpty()){notice("Create a team roster first.");return;}
                targetTeamId=teams.keySet().iterator().next();
            }
            showPlayerImportPreview(pObj, targetTeamId);
        }catch(Exception e){notice("Import failed: "+e.getMessage());}
    }

    private void showPlayerImportPreview(JSONObject pObj, String targetTeamId){
        if(!coach() || (!lock().isEmpty() && !lock().equals(targetTeamId))){notice("Only the assigned coach may edit this roster.");return;}
        JSONObject targetTeam=teamsLocal().get(targetTeamId);
        String teamName=targetTeam!=null?targetTeam.optString("name","Selected Team"):"Destination Team";
        String name=pObj.optString("name",pObj.optString("playerName","Player"));
        String core=core(pObj);
        if(core.isBlank()){notice("Player profile is missing a permanent ID.");return;}
        String number=pObj.optString("number",pObj.optString("jerseyNumber",""));
        String primaryPos=pObj.optString("primaryPosition",pObj.optString("position",""));
        String secondaryPos=pObj.optString("secondaryPosition","");
        String divisionStr=pObj.optString("division","");
        String categoryStr=pObj.optString("category","");

        LinearLayout form=new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(dp(20),0,dp(20),0);

        TextView titleView=new TextView(this);
        titleView.setText("Player: "+name);
        titleView.setTextSize(17);
        titleView.setTypeface(Typeface.DEFAULT,Typeface.BOLD);
        titleView.setTextColor(INK);
        form.addView(titleView);

        TextView idView=new TextView(this);
        idView.setText("Permanent ID: "+core);
        idView.setTextSize(13);
        idView.setTextColor(MUTED);
        form.addView(idView);

        if(!primaryPos.isEmpty()||!secondaryPos.isEmpty()){
            TextView posView=new TextView(this);
            posView.setText("Position: "+primaryPos+(secondaryPos.isEmpty()?"":" / "+secondaryPos));
            posView.setTextSize(13);
            posView.setTextColor(MUTED);
            form.addView(posView);
        }

        if(!divisionStr.isEmpty()||!categoryStr.isEmpty()){
            TextView divView=new TextView(this);
            divView.setText("Division/Category: "+divisionStr+(categoryStr.isEmpty()?"":" · "+categoryStr));
            divView.setTextSize(13);
            divView.setTextColor(MUTED);
            form.addView(divView);
        }

        TextView teamView=new TextView(this);
        teamView.setText("Destination Team: "+teamName);
        teamView.setTextSize(14);
        teamView.setTypeface(Typeface.DEFAULT,Typeface.BOLD);
        teamView.setPadding(0,dp(6),0,0);
        teamView.setTextColor(DEFAULT_HEADING);
        form.addView(teamView);

        TextView labelNum=new TextView(this);
        labelNum.setText("Jersey Number for Team:");
        labelNum.setTextSize(13);
        labelNum.setPadding(0,dp(6),0,0);
        labelNum.setTextColor(INK);
        form.addView(labelNum);

        EditText numInput=new EditText(this);
        numInput.setSingleLine();
        numInput.setInputType(InputType.TYPE_CLASS_NUMBER);
        numInput.setText(number);
        form.addView(numInput);

        AlertDialog dialog=new AlertDialog.Builder(this)
            .setTitle("Import Player Profile")
            .setView(form)
            .setNeutralButton("Change Team",(d,w)->{
                var teams=teamsLocal();
                String[] names=teams.values().stream().map(t->t.optString("name","Team")).toArray(String[]::new);
                String[] ids=teams.keySet().toArray(new String[0]);
                new AlertDialog.Builder(this).setTitle("Select Destination Team").setItems(names,(d2,i)->{
                    showPlayerImportPreview(pObj, ids[i]);
                }).show();
            })
            .setNegativeButton("Cancel",null)
            .setPositiveButton("Add to Roster",null)
            .create();

        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            String chosenNum=numInput.getText().toString().trim();
            addImportedPlayerToRoster(pObj, targetTeamId, core, chosenNum, dialog);
        });
    }

    private void addImportedPlayerToRoster(JSONObject pObj, String targetTeamId, String core, String chosenNum, AlertDialog dialog){
        try{
            if(!coach() || (!lock().isEmpty() && !lock().equals(targetTeamId)))throw new IOException("Wrong assigned team");
            JSONArray roster=getTeamRoster(targetTeamId);
            boolean exists=false;
            int existingIndex=-1;
            for(int i=0;i<roster.length();i++){
                JSONObject existing=roster.optJSONObject(i);
                if(existing!=null && (core.equals(core(existing)) || pObj.optString("id").equals(existing.optString("id")))){
                    exists=true;
                    existingIndex=i;
                    break;
                }
            }

            if(!chosenNum.isEmpty()){
                for(int i=0;i<roster.length();i++){
                    if(i==existingIndex)continue;
                    JSONObject other=roster.optJSONObject(i);
                    if(other!=null && chosenNum.equals(other.optString("number",other.optString("jerseyNumber")))){
                        notice("Note: Jersey #"+chosenNum+" is already assigned to "+other.optString("name","another player"));
                    }
                }
            }

            if(exists){
                final int updateIdx=existingIndex;
                new AlertDialog.Builder(this)
                    .setTitle("Player Already Exists")
                    .setMessage("Player "+pObj.optString("name")+" already exists on this roster. Update information?")
                    .setNegativeButton("Cancel",null)
                    .setPositiveButton("Update Existing",(d,w)->{
                        try{
                            JSONObject existingPlayer=roster.getJSONObject(updateIdx);
                            existingPlayer.put("name",pObj.optString("name",existingPlayer.optString("name")));
                            existingPlayer.put("number",chosenNum);
                            existingPlayer.put("position",pObj.optString("primaryPosition",existingPlayer.optString("position")));
                            existingPlayer.put("primaryPosition",pObj.optString("primaryPosition",existingPlayer.optString("primaryPosition")));
                            existingPlayer.put("secondaryPosition",pObj.optString("secondaryPosition",existingPlayer.optString("secondaryPosition")));
                            existingPlayer.put("bio",pObj.optString("bio",existingPlayer.optString("bio")));
                            roster.put(updateIdx,existingPlayer);
                            saveTeamRoster(targetTeamId,roster);
                            selectedRosterTeam=targetTeamId;
                            section="Rosters";
                            notice("Updated player "+pObj.optString("name")+" on roster");
                            if(dialog!=null)dialog.dismiss();
                            render(false);
                        }catch(Exception e){notice("Update failed: "+e.getMessage());}
                    }).show();
                return;
            }

            if(roster.length()>=15)throw new IOException("Maximum 15 players per tournament roster");
            String teamSpecificId=core;
            JSONObject newPlayer=new JSONObject();
            newPlayer.put("id",teamSpecificId);
            newPlayer.put("corePlayerId",core);
            newPlayer.put("permanentPlayerId",core);
            newPlayer.put("name",pObj.optString("name",pObj.optString("playerName","")));
            newPlayer.put("number",chosenNum);
            newPlayer.put("position",pObj.optString("primaryPosition",pObj.optString("position","")));
            newPlayer.put("primaryPosition",pObj.optString("primaryPosition",pObj.optString("position","")));
            newPlayer.put("secondaryPosition",pObj.optString("secondaryPosition",""));
            newPlayer.put("bio",pObj.optString("bio",""));

            roster.put(newPlayer);
            saveTeamRoster(targetTeamId,roster);
            selectedRosterTeam=targetTeamId;
            section="Rosters";
            notice("Imported player "+pObj.optString("name")+" to roster!");
            if(dialog!=null)dialog.dismiss();
            render(false);
        }catch(Exception e){notice("Import error: "+e.getMessage());}
    }

    private void selectExistingSavedPlayerDialog(String teamId){
        var prefs=getPreferences(0);
        String profilesJson=prefs.getString("savedProfilesList","[]");
        List<JSONObject> profileList=new ArrayList<>();
        try{
            JSONArray arr=new JSONArray(profilesJson);
            for(int i=0;i<arr.length();i++) profileList.add(arr.getJSONObject(i));
        }catch(Exception ignored){}

        if(profileList.isEmpty()){
            notice("No saved profiles found on device.");
            return;
        }

        String[] names=new String[profileList.size()];
        for(int i=0;i<profileList.size();i++) names[i]=profileList.get(i).optString("name","Saved Player "+(i+1));

        new AlertDialog.Builder(this).setTitle("Select Saved Player").setItems(names,(d,i)->{
            showPlayerImportPreview(profileList.get(i), teamId);
        }).show();
    }
}

