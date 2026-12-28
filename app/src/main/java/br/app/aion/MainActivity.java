package br.app.aion;

import android.app.Activity;
import android.content.Context;
import android.content.res.Configuration;
import android.graphics.*;
import android.net.Uri;
import android.os.*;
import android.view.*;
import android.webkit.*;
import android.widget.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class MainActivity extends Activity {
    private static final String ROOM="https://iqoption.com/traderoom/";
    private static final int MINT=0xff64ebc3,INK=0xff0d1c25;
    private final Handler main=new Handler(Looper.getMainLooper());
    private final ExecutorService analyze=Executors.newSingleThreadExecutor();
    private final Reader.Sample[] samples=new Reader.Sample[3];
    private WebView web;
    private Updates updates;
    private TextView info;
    private Button read,format,area;
    private Crop crop;
    private PowerManager power;
    private Rect roi;
    private boolean running,foreground,ready;
    private int count,generation,mode;
    private boolean warmCapture;
    private String captureInfo="Aguardando imagem";
    private boolean paused;
    private String practice;
    private Button demo;

    private Projection last=new Projection("","","");
    private String noClick;
    private int incomplete;
    private boolean awaitingIQ;
    private void receipt(String status){
        awaitingIQ=false;
        last.delivery=status;
        record(last.signal+" · "+status);
    }
    private final RetryWindow retries=new RetryWindow();
    private void callIQ(String op,int side,java.util.function.Consumer<org.json.JSONObject> cb){
        if(!foreground||!inRoom()||!hasWindowFocus()||practice==null){
            if("scene".equals(op)){scene="Página indisponível";return;}
            info.setText("Sala indisponível. Sem confirmação da IQ.");return;
        }
        int token=generation;
        String script=practice+"("+org.json.JSONObject.quote(op)+","+org.json.JSONObject.quote("")+","+side+","+(System.currentTimeMillis()+1800L)+")";
        web.evaluateJavascript(script,answer->{
            if(token!=generation)return;
            try{cb.accept(new org.json.JSONObject(answer));}
            catch(org.json.JSONException|NullPointerException e){
                if("scene".equals(op)){scene="Controles não verificáveis";return;}
                info.setText("Resposta indisponível. Confira o histórico antes de repetir.");
            }
        });
    }
    // The review branch has no order submission or dialog confirmation call.
    private int iqTouches;
    private boolean canPrepareReview(int token,int touches,long until){
        return generation==token&&touches==iqTouches&&running&&!paused&&foreground&&!showing
            &&hasWindowFocus()&&web.isShown()&&inRoom()&&!pending.isEmpty()
            &&SystemClock.elapsedRealtime()<until;
    }
    private void focusReview(int token,int touches,long until,int attempt,Runnable once){
        if(!canPrepareReview(token,touches,until))return;
        if(!web.hasFocus())web.requestFocus();
        // Only the read-only focus probe can repeat. Never replay a click.
        web.evaluateJavascript("document.hasFocus() && !document.hidden",result->{
            if(!canPrepareReview(token,touches,until))return;
            if("true".equals(result)&&web.hasFocus()){once.run();return;}
            if(attempt<3){
                main.postDelayed(()->focusReview(token,touches,until,attempt+1,once),100);
            }else{
                last.delivery="Prévia local · foco da IQ indisponível";
                record(last.report());
                info.setText(last.delivery+" · Sem clique");
            }
        });
    }
    private void reviewIQ(long now){
        final int token=generation;
        final String title="3/3 · "+(forecast>0?"ACIMA / HIGHER":"ABAIXO / LOWER")+" · "+clock(now);
        final String fallback="Prévia local · Confira ativo, valor e prazo na IQ. Nenhum clique automático.";
        last.delivery=fallback;save();
        info.setText(title+"\n"+fallback);
        if(paused||!foreground||!hasWindowFocus()||practice==null||!inRoom())return;
        final long until=SystemClock.elapsedRealtime()+1500L;
        int touches=iqTouches;
        focusReview(token,touches,until,0,()->refreshReview(token,title,until,touches,0));
    }
    private void refreshReview(int token,String title,long until,int touches,int attempt){
        if(!canPrepareReview(token,touches,until)||previewRequested)return;
        int width=web.getWidth(),height=web.getHeight();
        if(roi!=null||(previousPair!=null&&pairWidth==width&&pairHeight==height
                &&SystemClock.elapsedRealtime()-pairCaptured<900)){
            openReview(token,title,until);
            return;
        }
        if(attempt>=2||width<100||height<100){
            last.delivery="Prévia local · posições indisponíveis após mudança de área";
            record(last.report());
            info.setText(title+"\n"+last.delivery);
            return;
        }
        int[] xy=new int[2];
        web.getLocationInWindow(xy);
        int w=Math.min(width,1200),h=Math.max(1,height*w/width);
        Bitmap frame=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888);
        long captured=SystemClock.elapsedRealtime();
        try{
            PixelCopy.request(getWindow(),new Rect(xy[0],xy[1],xy[0]+width,xy[1]+height),frame,status->{
                if(!canPrepareReview(token,touches,until)){frame.recycle();return;}
                if(status!=PixelCopy.SUCCESS){
                    frame.recycle();
                    refreshReview(token,title,until,touches,attempt+1);
                    return;
                }
                analyze.execute(()->{
                    int[] pixels=new int[w*h];
                    frame.getPixels(pixels,0,w,0,0,w,h);
                    frame.recycle();
                    int[] pair=SurfaceMap.locate(pixels,w,h);
                    main.post(()->{
                        if(!canPrepareReview(token,touches,until)||previewRequested)return;
                        if(width==web.getWidth()&&height==web.getHeight()&&pair!=null){
                            pairWidth=width;
                            pairHeight=height;
                            pairCaptured=captured;
                            observe(pair);
                        }
                        refreshReview(token,title,until,touches,attempt+1);
                    });
                });
            },main);
        }catch(IllegalArgumentException e){
            frame.recycle();
            refreshReview(token,title,until,touches,attempt+1);
        }
    }
    private void openReview(int token,String title,long until){
        long remaining=until-SystemClock.elapsedRealtime();
        if(remaining<=0)return;
        final int[] pair=previousPair;
        final int touches=iqTouches;
        final int direction=forecast;
        String centers=pair==null?"null":java.util.Arrays.toString(pair);
        String script=practice+"('review','',"+forecast+","+(System.currentTimeMillis()+remaining)+","+centers+")";
        web.evaluateJavascript(script,raw->{
            if(token!=generation||paused||!foreground||pending.isEmpty())return;
            try{
                org.json.JSONObject answer=new org.json.JSONObject(raw);
                String fields=answer.optString("summary","");
                if(!fields.isEmpty())readExpiry(fields);
                boolean nativeTap=answer.optBoolean("nativeTap")&&pair!=null&&
                    canPrepareReview(token,touches,until)&&!previewRequested&&web.hasFocus()&&
                    pair==previousPair&&SystemClock.elapsedRealtime()-pairCaptured<1500&&
                    pairWidth==web.getWidth()&&pairHeight==web.getHeight();
                if(nativeTap){
                    previewRequested=true;
                    int offset=direction>0?0:2;
                    pressIqSurface(pair[offset]*pairWidth/100f,pair[offset+1]*pairHeight/100f);
                }
                if(!answer.optBoolean("ok")&&!nativeTap){
                    last.delivery="Prévia local · "+answer.optString("reason","Dados indisponíveis")+" · "+fields;
                    record(last.report());info.setText(title+" · Prévia local\n"+fields+"\nSem clique · "+answer.optString("reason","Confira na IQ"));
                    return;
                }
                previewRequested=true;
                rearmPending=true;
                last.delivery="Prévia solicitada · "+fields;
                last.review="Confira a janela da IQ. Sem confirmação pelo AION.";
                record(last.report());
                info.setText(title+"\n"+fields+"\nConfira a janela da IQ antes de agir.");
                main.postDelayed(()->{
                    if(token!=generation||!foreground||!running||paused||!hasWindowFocus()||!inRoom())return;
                    web.evaluateJavascript(practice+"('inspect','',"+forecast+",0)",reply->{
                        if(token!=generation||!foreground||!running||paused)return;
                        boolean shown=false;
                        try{shown=new org.json.JSONObject(reply).optBoolean("ok");}
                        catch(org.json.JSONException|NullPointerException ignored){}
                        last.review=shown?"Janela detectada · só você confirma ou cancela na IQ.":
                            "Janela não verificada · confira o histórico antes de repetir.";
                        record(last.report());info.setText(title+"\n"+fields+"\n"+last.review);
                    });
                },900);
            }catch(org.json.JSONException|NullPointerException ignored){
                info.setText(title+"\nRetorno incerto. Confira a IQ antes de repetir.");
                last.delivery="Retorno da prévia desconhecido";save();
            }
        });
    }
    private void pressIqSurface(float x,float y){
        long down=SystemClock.uptimeMillis();
        for(int action:new int[]{MotionEvent.ACTION_DOWN,MotionEvent.ACTION_UP}){
            MotionEvent event=MotionEvent.obtain(down,SystemClock.uptimeMillis(),action,x,y,0);
            try{web.dispatchTouchEvent(event);}finally{event.recycle();}
        }
    }
    private String visual="Aguardando captura",scene="Aguardando controles";
    private int[] previousPair;
    private long pairCaptured;
    private int pairWidth,pairHeight;
    private boolean moved;
    private int sceneRequest;
    private void observe(int[] pair){
        if(SurfaceMap.shifted(previousPair,pair))moved=true;
        previousPair=pair;
        visual=roi!=null?"Área selecionada · controles fora da análise visual":SurfaceMap.describe(pair)+(moved?" · posição mudou":"");
        int request=++sceneRequest;
        if(showing)display();
        callIQ("scene",0,r->{
            if(request!=sceneRequest)return;
            scene=r.optString("summary",r.optString("reason","Controles indisponíveis"));
            org.json.JSONArray up=r.optJSONArray("up"),down=r.optJSONArray("down");
            if(pair!=null&&up!=null&&down!=null){
                boolean match=Math.abs(up.optInt(0)-pair[0])<=5&&Math.abs(up.optInt(1)-pair[1])<=5&&
                    Math.abs(down.optInt(0)-pair[2])<=5&&Math.abs(down.optInt(1)-pair[3])<=5;
                scene+=match?" · posições conferem":" · posições divergem";
            }
            if(showing)display();
        });
    }
    private void auditHistory(String message){
        record(clock(System.currentTimeMillis())+" · "+message);
        info.setText(message);
    }
    private void verifyPanel(int guard,int attempt){
        main.postDelayed(()->{
            if(generation!=guard||!foreground||!paused||!hasWindowFocus()||!inRoom())return;
            callIQ("historyState",0,h->{
                if(h.optBoolean("ok"))auditHistory(h.optString("summary"));
                else if(attempt<3)verifyPanel(guard,attempt+1);
                else auditHistory("Histórico não verificado · aceite desconhecido. Confira na IQ.");
            });
        },attempt==1?500:1100);
    }
    private void openHistory(){
        if(!paused||!foreground||!inRoom()||!hasWindowFocus())return;
        int guard=generation;
        callIQ("openHistory",0,h->{
            if(!h.optBoolean("ok")){auditHistory(h.optString("reason","Histórico indisponível"));return;}
            auditHistory("Histórico solicitado · aguardando o painel da IQ");
            verifyPanel(guard,1);
        });
    }
    private int misses;
    private long checkpoint;
    private LiveTrack live=new LiveTrack();
    private boolean interim(long now){
        return count>0&&count<3&&pending.isEmpty()&&now<checkpoint;
    }
    private void nextFrame(){
        main.postDelayed(tick,ThermalPolicy.delay(power.getCurrentThermalStatus(),checkpoint-SystemClock.elapsedRealtime()));
    }
    private android.content.SharedPreferences db;
    private Lab.Model model;
    private Shadow shadow=new Shadow();
    private double[] features;
    private int forecast,alt,minutes;
    private long due;
    private int expirySamples,expiryHits,visibleResults;
    private long expiryDue;
    private String expiryNote;

    private void readExpiry(String fields){
        String time=fields.substring(fields.lastIndexOf('·')+1).trim();
        if(!time.matches("(?:[01]?[0-9]|2[0-3]):[0-5][0-9](?::[0-5][0-9])?"))return;
        String[] parts=time.split(":");
        java.util.Calendar target=java.util.Calendar.getInstance();
        target.set(java.util.Calendar.HOUR_OF_DAY,Integer.parseInt(parts[0]));
        target.set(java.util.Calendar.MINUTE,Integer.parseInt(parts[1]));
        target.set(java.util.Calendar.SECOND,parts.length==3?Integer.parseInt(parts[2]):0);
        target.set(java.util.Calendar.MILLISECOND,0);
        long wait=target.getTimeInMillis()-System.currentTimeMillis();
        if(wait<0){
            target.add(java.util.Calendar.DATE,1);
            wait=target.getTimeInMillis()-System.currentTimeMillis();
        }
        if(wait<2000||wait>3600000L||!pending.contains(" → ")||!pending.contains(" · "))return;
        expiryDue=SystemClock.elapsedRealtime()+wait;
        due=expiryDue;
        expiryNote="IQ "+time+" · relógio do Galaxy";
        pending=pending.substring(0,pending.indexOf(" → "))+" → "+clock(target.getTimeInMillis())+pending.substring(pending.indexOf(" · "))+" · "+expiryNote;
        save();
        main.removeCallbacks(tick);
        scheduleFollowUp();
    }
    private boolean previewRequested;
    private String pending="",history="";
    private boolean showing;
    private TextView journal;
    private LinearLayout journalPanel;
    private ScrollView journalScroll;
    private Button log;
    private String clock(long t){
        return android.text.format.DateFormat.format("dd/MM HH:mm:ss",t).toString();
    }
    private String getVersionLabel(){
        try{return getPackageManager().getPackageInfo(getPackageName(),0).versionName;}
        catch(android.content.pm.PackageManager.NameNotFoundException e){return "Galaxy";}
    }
    private void display(){
        journal.setText("AION "+getVersionLabel()+" · "+(pending.isEmpty()?"sem medição pendente":paused?"medição pausada":running?"acompanhando":"aguardando retorno")+"\n"+(lastHeat>=2?"Calor · intervalo de 8 s\n":"")+captureInfo+" · "+(web!=null&&web.hasFocus()?"IQ com foco":"IQ sem foco")+"\n"+scene+"\n"+visual+"\n"+(last.signal.isEmpty()?"":last.report()+"\n\n")+"Resultados visíveis em acompanhamento "+visibleResults+"\nPrazo local · "+minutes+" min · leituras incompletas "+incomplete+"\nVisual até o vencimento · original "+expiryHits+" · inverso "+(expirySamples-expiryHits)+" · total "+expirySamples+"\n"+model.summary()+"\n"+shadow.report()+
            "\n"+(pending.isEmpty()?"":"Em curso · "+pending+"\n")+history);

    }
    private boolean save(){
        display();
        boolean ok=db.edit().putString("shadow1",shadow.save()).putInt("visibleResults",visibleResults).putInt("expirySamples",expirySamples).putInt("expiryHits",expiryHits).putString("state",model.save()).putString("pending",pending)
            .putString("signal",last.signal).putString("delivery",last.delivery).putString("review",last.review)
            .putInt("incomplete",incomplete).putBoolean("awaitingIQ",awaitingIQ)
            .putString("history",history).putInt("minutes",minutes).commit();
        if(!ok){paused=true;info.setText("Falha ao salvar. Leitura pausada.");}
        return ok;
    }
    private void record(String row){
        history=row+"\n\n"+history;
        int pos=history.indexOf("\n\n",12000);
        if(pos>=0)history=history.substring(0,pos+2);
        save();
    }
    private void cancelPending(String why){
        if(pending.isEmpty())return;
        String prior=pending;pending="";model.invalid++;last.review="Medição interrompida · "+why;
        record(prior+"\n"+last.review);
    }
    private void toggleJournal(){
        showing=!showing;
        journalPanel.setVisibility(showing?View.VISIBLE:View.GONE);
        log.setText(showing?"Voltar":"Diário");
        if(showing){
            display();
            journalScroll.scrollTo(0,0);
            main.removeCallbacks(tick);
        }else{
            web.requestFocus();
            if(running){
                main.removeCallbacks(tick);
                main.postDelayed(tick,300);
            }else schedule(300);
        }
    }
    private void chooseTime(){
        if(!paused){Toast.makeText(this,"Pause antes de mudar o prazo.",Toast.LENGTH_SHORT).show();return;}
        new android.app.AlertDialog.Builder(this).setTitle("Prazo virtual após a 3ª leitura")
          .setItems(new String[]{"1 minuto","5 minutos","10 minutos"},(dialog,i)->{
            int next=new int[]{1,5,10}[i];if(next==minutes)return;
            getSharedPreferences("lab",0).edit().putInt("horizon",next).commit();
            cancelPending("prazo alterado");
            minutes=next;openLab();log.setText(showing?"Voltar":"Diário");
            info.setText("Prazo virtual "+minutes+" min. Toque em Retomar.");
          }).show();
    }
    private void openLab(){
        db=getSharedPreferences("lab-"+minutes,0);
        shadow=Shadow.load(db.getString("shadow1",""));
        model=Lab.Model.load(db.getString("state",""));
        pending=db.getString("pending","");history=db.getString("history","");
        last=new Projection(db.getString("signal",""),db.getString("delivery",""),db.getString("review",""));
        visibleResults=db.getInt("visibleResults",0);
        expirySamples=db.getInt("expirySamples",0);
        expiryHits=db.getInt("expiryHits",0);
        incomplete=db.getInt("incomplete",0);
        awaitingIQ=db.getBoolean("awaitingIQ",false);
        if(awaitingIQ)receipt("Retorno incerto após reinício · confira a IQ");
        cancelPending("aplicativo reiniciado");display();
    }
    private final Runnable launch=this::autoStart;
    private void autoStart(){
        if(showing||paused||!foreground||running||!hasWindowFocus()||crop.getVisibility()==View.VISIBLE)return;
        ready=inRoom();
        if(!ready){
            info.setText("Entre na sala da IQ. A leitura começa sozinha.");
            schedule(3000);return;
        }
        if(!pending.isEmpty()){
            // Keep the original frame, forecast and monotonic deadline across a temporary pause.
            generation++;
            running=true;
            read.setText("Pausar");
            info.setText("Retomando conferência · "+expiryNote);
            main.removeCallbacks(tick);
            main.post(tick);
            return;
        }
        startRead();
    }
    private void schedule(long delay){
        main.removeCallbacks(launch);
        if(foreground&&!paused)main.postDelayed(launch,delay);
    }
    private final PowerManager.OnThermalStatusChangedListener temperature=this::checkHeat;
    private int dp(int n){return Math.round(n*getResources().getDisplayMetrics().density);}
    private Button button(String text,View.OnClickListener listener){
        Button b=new Button(this);b.setText(text);b.setTextColor(MINT);
        b.setTextSize(14);b.setAllCaps(false);b.setPadding(dp(5),0,dp(5),0);
        b.setMinWidth(0);b.setMinimumWidth(0);b.setBackgroundColor(0xff18323c);
        b.setOnClickListener(listener);return b;
    }
    private static boolean trusted(Uri u){
        String host=u.getHost();
        return "https".equals(u.getScheme()) && u.getUserInfo()==null &&
            (u.getPort()==-1||u.getPort()==443) && host!=null &&
            (host.equals("iqoption.com")||host.endsWith(".iqoption.com"));
    }
    private boolean inRoom(){
        if(web.getUrl()==null)return false;
        Uri u=Uri.parse(web.getUrl());
        return trusted(u) && ("/traderoom".equals(u.getPath())||"/traderoom/".equals(u.getPath()));
    }
    @Override public void onCreate(Bundle state){
        super.onCreate(state);
        if(Build.VERSION.SDK_INT>=30)getWindow().setDecorFitsSystemWindows(false);
        WebView.setWebContentsDebuggingEnabled(false);
        LinearLayout root=new LinearLayout(this);root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(INK);
        root.setOnApplyWindowInsetsListener((v,i)->{
            if(Build.VERSION.SDK_INT>=30)v.setPadding(i.getSystemWindowInsetLeft(),i.getSystemWindowInsetTop(),i.getSystemWindowInsetRight(),i.getSystemWindowInsetBottom());return i;
        });
        LinearLayout bar=new LinearLayout(this);
        area=button("Área",v->{
            paused=false;
            if(crop.getVisibility()==View.VISIBLE||roi!=null){
                resetArea();schedule(400);return;
            }
            stop("Opcional · arraste sobre o gráfico ou toque em Auto área.");
            crop.setVisibility(View.VISIBLE);area.setText("Auto área");
        });
        format=button("Auto",v->{
            mode=(mode+1)%3;
            format.setText(new String[]{"Auto","Linha","Velas"}[mode]);
            paused=false;hideCrop();stop("Reconhecendo o gráfico…");schedule(400);
        });
        read=button("Pausar",v->{
            if(showing)toggleJournal();
            paused=!paused;hideCrop();
            if(paused){
                suspendReading("Leitura pausada.");
                return;
            }
            // Retomar is an explicit request for a fresh scan, including the result screen.
            cancelPending("Nova leitura solicitada");
            rearmPending=false;
            due=0;
            stop("Buscando o gráfico…");
            web.requestFocus();
            schedule(250);
        });
        Button reload=button("IQ",v->{if(updates!=null&&updates.available()){updates.offer();return;}paused=false;resetArea();web.loadUrl(ROOM);});
        try(java.io.InputStream input=getAssets().open("practice.js");
            java.io.ByteArrayOutputStream out=new java.io.ByteArrayOutputStream()){
            byte[] buf=new byte[4096];int len;
            while((len=input.read(buf))!=-1)out.write(buf,0,len);
            practice=out.toString("UTF-8").trim();
        }catch(java.io.IOException e){practice=null;}
        demo=button("Prévia",v->{
            if(showing)toggleJournal();
            Toast.makeText(this,"Prévia automática após 3/3 em qualquer conta. Você confirma na IQ.",Toast.LENGTH_LONG).show();
        });
        Button historyButton=button("Hist. IQ",v->{
            if(!paused){Toast.makeText(this,"Pause a leitura antes de abrir o histórico da IQ.",Toast.LENGTH_SHORT).show();return;}
            if(showing)toggleJournal();
            openHistory();
        });
        log=button("Diário",v->toggleJournal());
        log.setOnLongClickListener(v->{chooseTime();return true;});
        for(Button b:new Button[]{reload,area,format,log,historyButton,demo,read}){
            b.setTextSize(12);b.setPadding(1,0,1,0);
            LinearLayout.LayoutParams params=new LinearLayout.LayoutParams(0,dp(36),1);
            params.setMargins(1,1,1,1);bar.addView(b,params);
        }
        read.setTextColor(INK);read.setBackgroundColor(MINT);
        root.addView(bar);
        updates=new Updates(this,reload,()->foreground&&!isFinishing()&&!isDestroyed(),()->{
            paused=true;stop("Atualização solicitada. Toque em Retomar para voltar.");
        });
        reload.setOnLongClickListener(v->{updates.check(true);return true;});
        info=new TextView(this);info.setTextColor(Color.WHITE);info.setTextSize(12);
        info.setPadding(dp(8),dp(2),dp(8),dp(2));info.setLines(2);info.setVerticalScrollBarEnabled(true);info.setMovementMethod(android.text.method.ScrollingMovementMethod.getInstance());
        info.setText("AION Galaxy · Segure IQ para consultar atualizações.");
        // Keep the IQ viewport stable as status messages change during capture.
        Paint.FontMetricsInt statusFont=info.getPaint().getFontMetricsInt();
        int statusHeight=2*info.getLineHeight()+
            (statusFont.ascent-statusFont.top)+(statusFont.bottom-statusFont.descent)+
            info.getPaddingTop()+info.getPaddingBottom();
        root.addView(info,new LinearLayout.LayoutParams(-1,statusHeight));
        journal=new TextView(this);journal.setTextColor(MINT);journal.setTextSize(14);
        journal.setPadding(dp(12),dp(6),dp(12),dp(6));journal.setTextIsSelectable(true);
        journalPanel=new LinearLayout(this);
        journalPanel.setOrientation(LinearLayout.VERTICAL);
        journalPanel.setBackgroundColor(INK);
        journalPanel.setClickable(true);
        journalScroll=new ScrollView(this);
        journalScroll.setScrollbarFadingEnabled(false);
        journalScroll.addView(journal,new FrameLayout.LayoutParams(-1,-2));
        journalPanel.addView(journalScroll,new LinearLayout.LayoutParams(-1,0,1));
        Button copy=button("Copiar diário",v->{
            android.content.ClipboardManager clipboard=getSystemService(android.content.ClipboardManager.class);
            clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Diário AION",journal.getText().toString()));
            Toast.makeText(this,"Diário copiado",Toast.LENGTH_SHORT).show();
        });
        journalPanel.addView(copy,new LinearLayout.LayoutParams(-1,dp(42)));
        journalPanel.setVisibility(View.GONE);
        minutes=getSharedPreferences("lab",0).getInt("horizon",10);openLab();
        FrameLayout stage=new FrameLayout(this);
        web=new WebView(this);
        web.setFocusable(true);
        web.setFocusableInTouchMode(true);
        web.setOnTouchListener((v,e)->{
            if(e.getActionMasked()==MotionEvent.ACTION_DOWN)iqTouches++;
            return false;
        });
        WebSettings prefs=web.getSettings();
        prefs.setJavaScriptEnabled(true);prefs.setDomStorageEnabled(true);
        prefs.setAllowFileAccess(false);prefs.setAllowContentAccess(false);
        prefs.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        prefs.setMediaPlaybackRequiresUserGesture(true);
        prefs.setJavaScriptCanOpenWindowsAutomatically(false);
        prefs.setUseWideViewPort(true);prefs.setLoadWithOverviewMode(true);
        web.setWebViewClient(new WebViewClient(){
            @Override public boolean shouldOverrideUrlLoading(WebView v,WebResourceRequest req){
                if(!req.isForMainFrame())return false;
                if(trusted(req.getUrl()))return false;
                stop("Destino externo bloqueado. O acesso pode exigir o navegador oficial.");return true;
            }
            @Override public void onPageStarted(WebView v,String url,Bitmap icon){
                ready=false;resetArea(); stop("Carregando a IQ…");
            }
            @Override public void onPageFinished(WebView v,String url){
                ready=inRoom();
                if(!running&&!paused){info.setText(ready?"Procurando gráfico…":"Conclua o acesso na página da IQ.");schedule(1300);}
            }
            @Override public void onReceivedError(WebView v,WebResourceRequest r,WebResourceError error){
                if(r.isForMainFrame()){ready=false; stop("Falha ao abrir a IQ. Verifique a conexão e toque em Abrir IQ.");}
            }
        });
        stage.addView(web);crop=new Crop(this);stage.addView(crop);hideCrop();
        stage.addView(journalPanel,new FrameLayout.LayoutParams(-1,-1));
        root.addView(stage,new LinearLayout.LayoutParams(-1,0,1));setContentView(root);
        web.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob)->{
            if(r-l==or-ol&&b-t==ob-ot)return;
            previousPair=null;
            visual="Área alterada · renovando posições";
            sceneRequest++;
            pairCaptured=0;
            if(roi!=null&&(roi.right>r-l||roi.bottom>b-t))hideCropAndClearArea();
            if(!running)schedule(1400);
        });
        power=getSystemService(PowerManager.class);
        checkHeat(power.getCurrentThermalStatus());
        web.loadUrl(ROOM);
    }
    private int lastHeat=-1;
    private void checkHeat(int level){
        // Thermal status affects sampling only. Android controls the device lifecycle.
        lastHeat=level;
    }
    private void suspendReading(String message){
        if(pending.isEmpty()){
            stop(message);
            return;
        }
        running=false;
        generation++;
        main.removeCallbacks(deadlineTask);
        main.removeCallbacks(tick);
        main.removeCallbacks(launch);
        read.setText(paused?"Retomar":"Pausar");
        info.setText(message+" · acompanhamento preservado");
    }
    private void stop(String message){
        if(awaitingIQ)receipt("Retorno incerto · confira a IQ");

        main.removeCallbacks(deadlineTask);cancelPending(message);running=false;generation++;main.removeCallbacks(tick);
        main.removeCallbacks(launch);
        if(info!=null)info.setTextColor(Color.WHITE);
        if(read!=null){read.setText(paused?"Retomar":"Pausar");}
        if(info!=null)info.setText(message);
    }
    private void hideCrop(){crop.setVisibility(View.GONE);crop.rect.setEmpty();area.setText(roi==null?"Área":"Auto área");}
    private void hideCropAndClearArea(){roi=null;hideCrop();}
    private void resetArea(){hideCropAndClearArea();misses=0;suspendReading(paused?"Leitura pausada.":"Localizando o gráfico…");}
    private long roundStart;
    private String elapsedLabel(){
        return String.format(java.util.Locale.ROOT,"%.1f s",(SystemClock.elapsedRealtime()-roundStart)/1000.0);
    }
    private void expireRound(){
        if(!running||!pending.isEmpty()||count>=3)return;
        incomplete++;
        String reason="Prazo interno · "+count+"/3 · "+elapsedLabel()+" · sem direção válida";
        record(clock(System.currentTimeMillis())+" · "+reason);
        stop(reason);schedule(4000);
    }
    private final Runnable deadlineTask=this::expireRound;
    static final class ClosedOption {
        // Match the two labels from the Galaxy layout, independent of the P/L amount.
        static int kind(int c){
            int r=c>>16&255,g=c>>8&255,b=c&255;
            if(r>185&&g>75&&g<155&&r>g+75&&b<65)return 1;
            if((r>120&&r>g+52&&r>b+50&&g<125)||(g>105&&g>r+40&&g>b+15))return 2;
            return 0;
        }
        static boolean matches(int[] pixels,int w,int left,int top,int width,int height,String pattern){
            double sum=0,squares=0,dot=0,ref=0,refSquares=0;
            int n=pattern.length();
            for(int i=0;i<n;i++){
                int x=left+((i%40)*2+1)*width/80;
                int y=top+((i/40)*2+1)*height/(2*(n/40));
                int c=pixels[y*w+x];
                int value=Math.min(c&255,Math.min(c>>8&255,c>>16&255));
                int target=pattern.charAt(i)-'A';
                sum+=value;squares+=value*value;dot+=value*target;
                ref+=target;refSquares+=target*target;
            }
            double score=(dot-sum*ref/n)/Math.sqrt((squares-sum*sum/n)*(refSquares-ref*ref/n));
            return score>0.56;
        }
        static boolean resultLabel(int[] pixels,int w,int left,int top,int width,int height,String pattern){
            if(matches(pixels,w,left,top,width,height,pattern))return true;
            // Candles touching the notification can widen either side.
            // Compare the title independently of the signed payout below it.
            String title=pattern.substring(0,360);
            int titleHeight=Math.round(height*9f/16);
            for(int trim=1;trim<=width/8;trim++){
                int panel=width-trim;
                if(panel<height*2.35||panel>height*2.65)continue;
                if(matches(pixels,w,left+trim,top,panel,titleHeight,title)
                    ||matches(pixels,w,left,top,panel,titleHeight,title))return true;
            }
            return false;
        }
        static int[] find(int[] pixels,int w,int h){
            boolean result=false;
            int[] button=null;
            boolean[] seen=new boolean[pixels.length];
            int[] queue=new int[pixels.length];
            for(int i=w*(h/6);i<pixels.length;i++){
                int color=kind(pixels[i]);
                if(color==0||seen[i])continue;
                int left=w,right=0,top=h,bottom=0,size=1;
                queue[0]=i;seen[i]=true;
                for(int j=0;j<size;j++){
                    int p=queue[j],x=p%w,y=p/w;
                    left=Math.min(left,x);right=Math.max(right,x);
                    top=Math.min(top,y);bottom=Math.max(bottom,y);
                    for(int k=0;k<4;k++){
                        int next=p+(k==0?-1:k==1?1:k==2?-w:w);
                        if(next<0||next>=pixels.length||seen[next]||Math.abs(next%w-x)>1||kind(pixels[next])!=color)continue;
                        seen[next]=true;queue[size++]=next;
                    }
                }
                int width=right-left+1,height=bottom-top+1;
                if(color==2&&width>=40&&height>=14){
                    // A candle touching the notification can extend its bounding box.
                    int[] rows=new int[height];
                    for(int j=0;j<size;j++)rows[queue[j]/w-top]++;
                    int first=0,last=height-1;
                    while(first<=last&&rows[first]<width*.55)first++;
                    while(last>=first&&rows[last]<width*.55)last--;
                    top+=first;
                    height=last-first+1;
                }
                if(width<40||height<14||size<width*height*.65)continue;
                double aspect=(double)width/height;
                if(color==1&&left>w*.72&&aspect>2.35&&aspect<3.15&&
                    matches(pixels,w,left,top,width,height,"DCBBBBBCCBBBBBBBCBCCBBBBBBBBBBBBBBBBBBCDBAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAABCABDFAEAEAEAAAAAAAAAAAAAAAAAAAAAAAAAAAAEODEIFGMBKAMDAAAAAAAAAAAAAAAAAAAAAAAAAAAEJFFFCKLEGAGGAAAAAAAAAAAAAAAAAAAAAAAAAAAEFLEIFGDMBELMAAAAAAAAAAAAAAAAAAAAAABMAAABCBADFAAFADAEAAAAAAAAAAAAAAAAAABAAAHPICAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAABAAAENDBAAAAAAAAAAABCAAAAAAAAAAAAAAAAAAABAAAAKAAAAHICKIAHJBBKACKFAAAAAAAAAAAAAAABAAAAAAAAEFEEHFGGBECNBKCKBAAAAAAAAAAAAAAAAAAAAAAAEDCELIEFABJIFLBIBAAAAAAAAAAAAAAAAAAAAAAACJIDGABJHEMIIIFLBAAAAAAAAAAAAAAAAAAAAAAAABCAAAADKABACACCAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAABAAAAAAAAAAAAAAAAAAAAABDCBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBD")){
                    if(button!=null)return null;
                    button=new int[]{(left+right)/2,(top+bottom)/2};
                }
                if(color==2&&right<w*.9&&aspect>2&&aspect<3&&
                    resultLabel(pixels,w,left,top,width,height,"CDDDDDDDCCCDDDCCDDDDDDDDDDDDDDDDDDDDDDDDBDDDCDDDCDDDCCCCDDDDDDDDDDDDDDDDDDDCDDDDDCDDCCCCCDDCDDDDDDDCCCCCCCCDCCCCCDDIHIDDECDDGGGHFGHEGDGHDGDHDFDDGGDEGGKDDDDFJGDDEDDDNJLFOFOFJDCGDNDFLEODJNDMNDEDDDDIDJDDEDDDMMLIOMNLJIDGKHEJFMKDIOIEMCDDDDDDDDCDEDCCCCDDCDDDDDDDDCDEDDDDGDDDDCKDDCDDDDCCDCCCDDDDDDDCCCDDDDDCDCDDCDDDDDDDDDDDDDCDDCDDDDDDIDDDDDDDDDDDDDDDDDDCCDDDDDDDDDDDCDDDDDDIIOFNCDDCCDDDDDDDDDDDDDDDDDDDDDDDCDDDEIIGMEPOEDDCCDDDDDDDDDDDDDDDDDDDDDDCCDDDDDDMDPPDLDDDDDDDDDDDDDDDDDDDDDDDDDDDCDDDDDDDMEDJDDDDDDDDDDDDDDDDDDDDDDDDDDDDCDDDDDDDDDDDDDDDDDDDDDDDDDDDDDDDDDDDDDDDCDDDDDDDDDDDDDDDDDDDDDDDDDDDDDDDDDDDDDDDCEDDDDDDDDDDDDDDDDDDDDDDDDDDDDDDDDDDDDDD"))result=true;
            }
            return result?button:null;
        }
    }

    private boolean rearmPending;
    private boolean confirmingTurn;
    private boolean closedFrame(int[] button,int width,int height,int touches,long captured){
        if(button==null||paused||showing||!foreground||!inRoom()||!hasWindowFocus()
            ||!web.isShown()||touches!=iqTouches||SystemClock.elapsedRealtime()-captured>900)return false;
        if(!pending.isEmpty()){
            visibleResults++;
            last.review="Resultado visível na IQ · medição encerrada · ordem sem vínculo confirmado";
            String row=pending;
            pending="";
            record(row+" · "+last.review);
        }
        due=0;
        rearmPending=true;
        stop(rearmClickSent?"Nova opção · aguardando resposta da IQ":"Resultado visível · aguardando nova opção");
        if(!rearmClickSent&&!paused){
            rearmClickSent=true;
            pressIqSurface(button[0]*web.getWidth()/(float)width,button[1]*web.getHeight()/(float)height);
            record(clock(System.currentTimeMillis())+" · Nova opção · toque solicitado");
        }
        schedule(1500);
        return true;
    }
    private void verifyControls(){
        int width=web.getWidth(),height=web.getHeight();
        int w=Math.min(900,width),h=Math.max(1,height*w/width);
        int[] xy=new int[2];
        web.getLocationInWindow(xy);
        Rect bounds=new Rect(xy[0],xy[1],xy[0]+width,xy[1]+height);
        Bitmap image=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888);
        int token=generation,touches=iqTouches;
        long captured=SystemClock.elapsedRealtime();
        try{
            PixelCopy.request(getWindow(),bounds,image,status->{
                if(status!=PixelCopy.SUCCESS||token!=generation){
                    image.recycle();
                    if(token==generation)schedule(1800);
                    return;
                }
                int[] pixels=new int[w*h];
                image.getPixels(pixels,0,w,0,0,w,h);
                image.recycle();
                analyze.execute(()->{
                    int[] next=ClosedOption.find(pixels,w,h);
                    int[] controls=SurfaceMap.locate(pixels,w,h);
                    main.post(()->{
                        if(token!=generation||paused||showing||!foreground||!rearmPending||running)return;
                        if(width!=web.getWidth()||height!=web.getHeight()||touches!=iqTouches){
                            schedule(1800);return;
                        }
                        if(closedFrame(next,w,h,touches,captured))return;
                        long remaining=due-SystemClock.elapsedRealtime();
                        if(remaining>0){
                            schedule(Math.min(remaining,2000));
                            return;
                        }
                        if(controls!=null){
                            rearmPending=false;
                            rearmClickSent=false;
                            schedule(1200);
                        }else schedule(1800);
                    });
                });
            },main);
        }catch(IllegalArgumentException e){image.recycle();schedule(1800);}
    }
    private boolean rearmClickSent;
    private boolean rearmChecking;
    private void checkNewOption(){
        if(rearmChecking)return;
        rearmChecking=true;
        final int token=generation;
        web.evaluateJavascript(("(() => {\n  const label = element => (element.innerText || element.getAttribute('aria-label') || '')\n    .normalize('NFD').replace(/[\\u0300-\\u036f]/g, '').trim().replace(/^\\+\\s*/, '').toLowerCase();\n  if (document.hidden || !document.hasFocus()) return 'wait';\n  const buttons = [...document.querySelectorAll('button,[role=button]')].filter(element => {\n    const box = element.getBoundingClientRect();\n    return box.width > 0 && box.height > 0 && element.contains(document.elementFromPoint(\n      box.left + box.width / 2, box.top + box.height / 2\n    ));\n  });\n  const next = buttons.filter(element => /^(nova opcao|nova operacao|new option|new trade)$/.test(label(element)));\n  if (ALLOW_CLICK && next.length === 1 && !next[0].disabled && next[0].getAttribute('aria-disabled') !== 'true') {\n    next[0].click();\n    return 'clicked';\n  }\n  const labels = buttons.map(label);\n  if (!next.length && labels.some(text => /^(acima|higher)$/.test(text))\n      && labels.some(text => /^(abaixo|lower)$/.test(text))) return 'ready';\n  return 'wait';\n})()").replace("ALLOW_CLICK",rearmClickSent?"false":"true"),result->{
            rearmChecking=false;
            if("\"clicked\"".equals(result))rearmClickSent=true;
            if(token!=generation||paused||showing||!foreground||!inRoom())return;
            if(rearmClickSent&&"\"clicked\"".equals(result)){
                record(clock(System.currentTimeMillis())+" · Nova opção · clique solicitado");
            }
            if("\"ready\"".equals(result)){
                rearmPending=false;
                rearmClickSent=false;
                schedule(1200);
                return;
            }
            info.setText("Aguardando a IQ liberar a próxima opção.");
            verifyControls();
        });
    }
    private void startRead(){
        checkHeat(power.getCurrentThermalStatus());
        if(!foreground)return;
        if(!ready||!inRoom()){info.setText("Abra a sala da IQ antes de iniciar.");return;}
        if(showing||paused||crop.getVisibility()==View.VISIBLE)return;
        if(web.getWidth()<100||web.getHeight()<100){schedule(1500);return;}
        if(hasWindowFocus()&&web.isShown()&&!showing&&!web.hasFocus())web.requestFocus();
        if(rearmPending){
            long remaining=due-SystemClock.elapsedRealtime();
            if(remaining>0){
                info.setText("Aguardando vencimento · "+((remaining+999)/1000)+" s");
                verifyControls();
                return;
            }
            checkNewOption();
            return;
        }
        confirmingTurn=false;warmCapture=lastHeat>=1;live=new LiveTrack();count=0;noClick="Modo de leitura";retries.reset();generation++;running=true;
        moved=false;scene="Lendo controles";visual="Aguardando captura";
        roundStart=SystemClock.elapsedRealtime();
        main.removeCallbacks(deadlineTask);main.postDelayed(deadlineTask,Lab.ROUND_MS);
        read.setText("Pausar");
        info.setText("Prévia automática · qualquer conta · você confirma na IQ.");
        main.postDelayed(tick,350);
    }
    private final Runnable tick=this::capture;
    private void capture(){
        if(!running||showing)return;
        checkHeat(power.getCurrentThermalStatus());
        if(!running)return;
        if(!hasWindowFocus()||!foreground||!inRoom()||!web.isShown()||(roi!=null&&(roi.right>web.getWidth()||roi.bottom>web.getHeight()))){
            resetArea();schedule(1800);return;
        }
        long captured=SystemClock.elapsedRealtime();

        int token=generation,selectedMode=mode,touches=iqTouches;
        int viewportWidth=web.getWidth(),viewportHeight=web.getHeight();
        if(viewportWidth<100||viewportHeight<100){main.postDelayed(tick,350);return;}
        boolean manual=roi!=null;
        // Request the selected pixels directly, before scaling. No second capture.
        Rect r=manual?new Rect(roi):new Rect(0,0,web.getWidth(),web.getHeight());
        boolean inspect=pending.isEmpty()&&!interim(captured);
        int[] xy=new int[2];web.getLocationInWindow(xy);r.offset(xy[0],xy[1]);
        float ratio=Reader.captureScale(r.width(),r.height(),warmCapture);
        int w=Math.max(1,Math.round(r.width()*ratio)),h=Math.max(1,Math.round(r.height()*ratio));
        Bitmap image=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888);
        try{
            PixelCopy.request(getWindow(),r,image,status->{
                if(!running||showing||token!=generation){image.recycle();return;}
                if(status!=PixelCopy.SUCCESS){image.recycle();if(!pending.isEmpty()&&captured<due){scheduleFollowUp();return;}if(interim(captured))nextFrame();else retry("Falha de captura Android ("+status+").");return;}
                analyze.execute(()->{
                    int[] pixels=new int[w*h];
                    image.getPixels(pixels,0,w,0,0,w,h);image.recycle();
                    int[] closed=manual?null:ClosedOption.find(pixels,w,h);
                    int[] pair=inspect&&!manual?SurfaceMap.locate(pixels,w,h):null;
                    Reader.Sample sample=Reader.find(pixels,w,h,selectedMode,manual);
                    main.post(()->{
                        if(token!=generation||!running||showing)return;
                        if(viewportWidth!=web.getWidth()||viewportHeight!=web.getHeight()||(manual&&roi==null)){
                            main.postDelayed(tick,350);return;
                        }
                        if(!manual&&r.width()==web.getWidth()&&r.height()==web.getHeight()
                            &&closedFrame(closed,w,h,touches,captured))return;
                        captureInfo=(manual?"Área ":"Tela ")+w+"×"+h+" · "+
                            (sample==null?"sem traçado":(sample.line?"Linha":"Velas")+" · "+sample.n+" pontos");
                        if(inspect){
                            pairCaptured=captured;
                            pairWidth=web.getWidth();pairHeight=web.getHeight();
                            observe(pair);
                        }
                        accept(sample,captured);
                    });
                });
            },main);
        }catch(IllegalArgumentException e){image.recycle();resetArea();schedule(1600);}
    }
    private void retry(String reason){
        if(pending.isEmpty()&&retries.preserve(count)){
            info.setText(reason+" Mantendo "+count+"/3. Nova captura em 1,5 s.");
            main.postDelayed(tick,1500);return;
        }
        if(pending.isEmpty()&&count>0&&count<3){
            incomplete++;record(clock(System.currentTimeMillis())+" · Leitura incompleta em "+count+"/3 · "+elapsedLabel()+" · "+reason);
        }
        misses=Math.min(4,misses+1);
        int seconds=misses*3;
        stop(reason+" Nova tentativa em "+seconds+" s.");
        schedule(seconds*1000L);
    }
    private void scheduleFollowUp(){
        long remaining=due-SystemClock.elapsedRealtime();
        main.postDelayed(tick,ThermalPolicy.delay(power.getCurrentThermalStatus(),remaining));
    }
    private void accept(Reader.Sample s,long captured){
        checkHeat(power.getCurrentThermalStatus());
        if(!running)return;
        if(!hasWindowFocus()||!inRoom()){suspendReading("Aguardando a sala.");schedule(2500);return;}
        if(!pending.isEmpty()){
            Lab.Match match=Lab.align(samples[2],s);
            if(captured<due){
                String progress=match==null?"Quadro sem referência comparável":
                    "Deslocamento visual "+Math.round(match.delta)+" px";
                info.setText("3/3 · "+Lab.direction(forecast)+" · conferência visual em "+
                    ((due-captured+999)/1000)+" s · "+expiryNote+"\n"+progress+"\n"+last.delivery);
                scheduleFollowUp();return;
            }
            int actual=Lab.outcome(match,captured-due);
            String outcome;
            if(expiryDue>0){
                if(actual!=0){
                    expirySamples++;
                    if(actual==forecast)expiryHits++;
                }
                outcome="Visual no vencimento · "+(actual==0?"inconclusivo":actual==forecast?"original acertou":"inverso acertou");
            }else{
                outcome="Prazo local · "+model.settle(features,forecast,alt,actual);
            }
            outcome+=" · "+shadow.finish(actual,expiryDue>0,captured-due);
            String detail=captured-due>2000?"captura atrasada":match==null?"histórico incompatível ou repetido":
                "Δ visual "+Math.round(match.delta)+" px"+(actual==0?" · abaixo da margem":"");
            String row=pending;pending="";last.review="Visual · "+outcome+" · "+detail;
            record(row+"\n"+clock(System.currentTimeMillis())+" · "+detail+" · "+outcome);
            if(previewRequested)rearmPending=true;
            stop("Virtual · "+outcome+" · "+detail+"\n"+model.summary());schedule(rearmPending?350:15000);return;
        }
        if(Lab.expired(SystemClock.elapsedRealtime()-roundStart)){expireRound();return;}
        if(interim(captured)){
            if(s!=null&&s.line==samples[0].line)live.add(s);
            info.setText("Ao vivo · "+count+"/3 · "+(samples[0].line?"Linha":"Velas")+"\n"+live.summary()+"\nPróxima leitura em "+((checkpoint-captured+999)/1000)+" s");
            nextFrame();return;
        }
        if(s==null){retry(captureInfo+" · "+new String[]{"Auto","Linha","Velas"}[mode]+".");return;}
        if(count>0&&(s.line!=samples[0].line||s.sameTrace(samples[count-1]))){
            retry("Formato alterado ou imagem repetida.");return;
        }
        live.add(s);retries.reset();samples[count++]=s;
        if(count<3){
            boolean aligned=count==2&&live.matched>=2&&live.turns==0&&live.sign*s.recent>0;
            long interval=aligned?Lab.SAMPLE_MS/2:Lab.SAMPLE_MS;
            info.setText("Leitura "+count+"/3 · "+(s.line?"Linha":"Velas")+" · próxima em "+interval/1000+" s");
            checkpoint=captured+interval;nextFrame();return;
        }
        main.removeCallbacks(deadlineTask);
        Lab.Match ab=Lab.align(samples[0],samples[1]),bc=Lab.align(samples[1],samples[2]);
        features=Lab.features(samples[0],samples[1],samples[2],ab,bc);
        long now=System.currentTimeMillis();misses=0;
        if(features==null){
            String pair=ab==null?(bc==null?"1–2 e 2–3":"1–2"):"2–3";
            String msg="3/3 · Falha de alinhamento "+pair+" · pontos "+samples[0].n+"/"+samples[1].n+"/"+samples[2].n;
            if(!s.line)msg=Reader.context(samples[0],samples[1],samples[2])+" · sem projeção\n"+msg;
            incomplete++;record(clock(now)+" · "+elapsedLabel()+" · "+msg);
            stop(msg+" · Nova rodada em 4 s.");schedule(4000);return;
        }
        live.refine(features);forecast=model.predict(features);alt=model.alternative(features);
        if(!s.line&&!Lab.motion(ab)&&!Lab.motion(bc)&&live.matched==0){
            String msg="3/3 · Velas alinhadas · variação dentro do ruído · sem envio";
            model.skipped++;record(clock(now)+" · "+elapsedLabel()+" · "+msg+" · "+Lab.audit(Lab.Model.score(model.active,features)));
            stop(msg);schedule(4000);return;
        }
        boolean extreme=forecast*features[3]>.78;
        boolean reversing=Lab.motion(bc)&&bc.delta*forecast<0;
        boolean fading=extreme&&(!Lab.motion(bc)||Math.abs(bc.delta)<Math.abs(ab.delta)*.5);
        if(forecast!=0&&(reversing||fading)){
            if(!confirmingTurn&&SystemClock.elapsedRealtime()-roundStart+4000<Lab.ROUND_MS){
                confirmingTurn=true;
                samples[0]=samples[1];samples[1]=samples[2];count=2;
                checkpoint=captured+4000;
                main.postDelayed(deadlineTask,Lab.ROUND_MS-(SystemClock.elapsedRealtime()-roundStart));
                info.setText("Movimento perdeu força · reconferindo em 4 s");
                nextFrame();return;
            }
            model.skipped++;
            record(clock(now)+" · Mudança de direção ou perda de força no extremo");
            stop("Movimento sem confirmação · nova leitura");schedule(4000);return;
        }
        if(forecast==0){
            model.skipped++;
            String audit="3/3 · "+elapsedLabel()+" · hipótese fraca · "+Lab.audit(Lab.Model.score(model.active,features));
            record(clock(now)+" · "+audit+" · sem envio · "+live.summary());
            stop(audit+" · sem envio");schedule(4000);return;
        }
        last=new Projection(clock(now)+" · 3/3 · "+elapsedLabel()+" · "+Lab.audit(Lab.Model.score(model.active,features))+" · v"+model.version+" · "+live.summary()+"\n"+visual,
            "Sem clique · "+noClick,
            "Visual em "+minutes+" min");
        record(last.report());
        if(paused){stop("Falha ao registrar a projeção. Sem clique.");return;}
        followProjection(now);
    }
    private void followProjection(long now){

        Reader.Sample s=samples[2];
        long duration=minutes*60000L;
        expiryDue=0;
        expiryNote="Vencimento IQ não lido";
        previewRequested=false;
        due=SystemClock.elapsedRealtime()+duration;
        String trial=shadow.begin(features,forecast);
        pending=clock(now)+" → "+clock(now+duration)+" · "+(s.line?"linha":"velas")+
            " · v"+model.version+" "+Lab.direction(forecast)+" · "+model.stage()+
            " · alternativa "+Lab.direction(alt)+" · referência y="+s.trace[s.n-1]+" px"+
            String.format(java.util.Locale.ROOT," · tendência %.2f, deslocamento %.2f, impulso %.2f, posição %.2f",
                features[0],features[1],features[2],features[3]);
        pending+=" · "+trial;
        if(!save()){stop("Falha ao registrar. Leitura pausada.");return;}
        info.setTextColor(MINT);
        info.setText("VIRTUAL · 3/3 · hipótese de "+Lab.direction(forecast)+" · "+minutes+" min\nConferência "+clock(now+duration)+" · "+model.stage()+"\nSem clique · "+noClick);
        scheduleFollowUp();
        // Account metadata cannot veto review. Respect explicit cancellation and user interaction.
        if(!"Ativação cancelada".equals(noClick)&&!"Interação na IQ".equals(noClick))reviewIQ(now);
    }
    @Override public void onWindowFocusChanged(boolean focus){
        super.onWindowFocusChanged(focus);
        if(web==null||paused)return;
        if(!focus&&running)suspendReading("Aguardando o retorno à sala.");
        if(focus&&!running)schedule(1200);
    }
    @Override protected void onResume(){
        super.onResume();foreground=true;
        power.addThermalStatusListener(getMainExecutor(),temperature);
        checkHeat(power.getCurrentThermalStatus());
        web.setVisibility(View.VISIBLE);web.onResume();web.resumeTimers();schedule(1200);updates.check(false);
    }
    @Override protected void onPause(){
        foreground=false;power.removeThermalStatusListener(temperature);
        suspendReading("Pausado em segundo plano.");
        web.onPause();web.pauseTimers();super.onPause();
    }
    @Override public void onConfigurationChanged(Configuration c){super.onConfigurationChanged(c);resetArea();schedule(1500);}
    @Override protected void onDestroy(){generation++;running=false;main.removeCallbacksAndMessages(null);analyze.shutdown();web.destroy();super.onDestroy();}
    private final class Crop extends View{
        final Rect rect=new Rect();int x,y;final Paint paint=new Paint();
        Crop(Context c){super(c);setBackgroundColor(0x44121e26);paint.setColor(MINT);paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(dp(2));}
        @Override protected void onDraw(Canvas c){c.drawRect(rect,paint);}
        @Override public boolean onTouchEvent(MotionEvent event){
            int px=Math.min(getWidth(),Math.max(0,(int)event.getX()));
            int py=Math.min(getHeight(),Math.max(0,(int)event.getY()));
            if(event.getActionMasked()==MotionEvent.ACTION_DOWN){x=px;y=py;}
            rect.set(Math.min(px,x),Math.min(py,y),Math.max(px,x),Math.max(py,y));invalidate();
            if(event.getActionMasked()==MotionEvent.ACTION_UP){
                if(rect.width()<140||rect.height()<70){info.setText("Marque um trecho maior do gráfico.");return true;}
                roi=new Rect(rect);hideCrop();info.setText("Área definida. Iniciando…");schedule(400);
            }
            return true;
        }
    }
}

