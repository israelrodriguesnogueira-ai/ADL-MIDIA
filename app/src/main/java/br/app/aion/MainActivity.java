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
    private TextView info;
    private Button read,format,area;
    private Crop crop;
    private PowerManager power;
    private Rect roi;
    private boolean running,foreground,ready,hot;
    private int count,generation,mode;
    private boolean reviewing;
    private final Runnable clearReview=()->{
        if(reviewing)stop("Revisão encerrada. Faça nova leitura se necessário.");
    };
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
            if(running||hot)return;
            if(crop.getVisibility()==View.VISIBLE){hideCrop();info.setText("Seleção cancelada.");return;}
            crop.setVisibility(View.VISIBLE);area.setText("Cancelar");
            info.setText("Arraste sobre a curva ou velas. Exclua os botões da IQ.");
        });
        format=button("Auto",v->{
            mode=(mode+1)%3;
            format.setText(new String[]{"Auto","Linha","Velas"}[mode]);
            info.setText("Modo alterado. Inicie nova leitura.");
        });
        read=button("Ler 3×",v->{if(reviewing)stop("Revisão encerrada.");else if(running)stop("Leitura interrompida.");else startRead();});
        Button reload=button("Abrir IQ",v->{if(!hot){resetArea();web.loadUrl(ROOM);}});
        for(Button b:new Button[]{reload,area,format,read}){
            LinearLayout.LayoutParams params=new LinearLayout.LayoutParams(0,dp(46),1);
            params.setMargins(1,1,1,1);bar.addView(b,params);
        }
        read.setTextColor(INK);read.setBackgroundColor(MINT);
        root.addView(bar);
        info=new TextView(this);info.setTextColor(Color.WHITE);info.setTextSize(14);
        info.setPadding(dp(12),dp(6),dp(12),dp(6));info.setLines(3);info.setVerticalScrollBarEnabled(true);info.setMovementMethod(android.text.method.ScrollingMovementMethod.getInstance());
        info.setText("AION · Abra a IQ e entre na sala. A ordem depende do seu toque na IQ.");
        root.addView(info);
        FrameLayout stage=new FrameLayout(this);
        web=new WebView(this);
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
                if(hot)return;
                ready=inRoom();
                if(!running&&!reviewing)info.setText(ready?"AION · Selecione Área e marque apenas o gráfico.":"Conclua o acesso na página da IQ.");
            }
            @Override public void onReceivedError(WebView v,WebResourceRequest r,WebResourceError error){
                if(r.isForMainFrame()){ready=false; stop("Falha ao abrir a IQ. Verifique a conexão e toque em Abrir IQ.");}
            }
        });
        stage.addView(web);crop=new Crop(this);stage.addView(crop);hideCrop();
        root.addView(stage,new LinearLayout.LayoutParams(-1,0,1));setContentView(root);
        power=getSystemService(PowerManager.class);
        checkHeat(power.getCurrentThermalStatus());
        if(!hot)web.loadUrl(ROOM);
    }
    private void checkHeat(int level){
        if(level>=PowerManager.THERMAL_STATUS_MODERATE){
            hot=true;stop("Aquecimento detectado. Feche o app e aguarde o aparelho esfriar.");
            hideCrop();web.onPause();web.pauseTimers();web.setVisibility(View.INVISIBLE);
        }else if(hot){
            hot=false;
            if(foreground){web.setVisibility(View.VISIBLE);web.resumeTimers();web.onResume();}
            info.setText("Leitura parada. Só retome quando o aparelho estiver frio.");
        }
    }
    private void stop(String message){
        running=false;generation++;main.removeCallbacks(tick);
        reviewing=false;main.removeCallbacks(clearReview);
        if(info!=null)info.setTextColor(Color.WHITE);
        if(read!=null){read.setText("Ler 3×");area.setEnabled(true);format.setEnabled(true);}
        if(info!=null)info.setText(message);
    }
    private void hideCrop(){crop.setVisibility(View.GONE);crop.rect.setEmpty();area.setText("Área");}
    private void resetArea(){roi=null;hideCrop();stop("Selecione novamente a área do gráfico.");}
    private void startRead(){
        checkHeat(power.getCurrentThermalStatus());
        if(hot||!foreground)return;
        if(!ready||!inRoom()){info.setText("Abra a sala da IQ antes de iniciar.");return;}
        if(roi==null||crop.getVisibility()==View.VISIBLE){info.setText("Toque em Área e arraste sobre o gráfico.");return;}
        count=0;generation++;running=true;
        area.setEnabled(false);format.setEnabled(false);read.setText("Parar");
        info.setText("AION · Lendo o gráfico. Mantenha o mesmo ativo e tamanho.");
        main.postDelayed(tick,350);
    }
    private final Runnable tick=this::capture;
    private void capture(){
        if(!running)return;
        checkHeat(power.getCurrentThermalStatus());
        if(!running)return;
        if(!hasWindowFocus()||!foreground||!inRoom()||!web.isShown()||roi==null||roi.right>web.getWidth()||roi.bottom>web.getHeight()){
            stop("A tela mudou. Selecione o gráfico novamente.");return;
        }
        int token=generation,selectedMode=mode;
        Rect r=new Rect(roi);int[] xy=new int[2];web.getLocationInWindow(xy);r.offset(xy[0],xy[1]);
        float ratio=Math.min(1f,Math.min(900f/r.width(),540f/r.height()));
        int w=Math.max(1,Math.round(r.width()*ratio)),h=Math.max(1,Math.round(r.height()*ratio));
        Bitmap image=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888);
        try{
            PixelCopy.request(getWindow(),r,image,status->{
                if(!running||token!=generation){image.recycle();return;}
                if(status!=PixelCopy.SUCCESS){image.recycle();stop("Imagem indisponível. Confira a área selecionada.");return;}
                analyze.execute(()->{
                    int[] pixels=new int[w*h];
                    image.getPixels(pixels,0,w,0,0,w,h);image.recycle();
                    Reader.Sample sample=Reader.analyze(pixels,w,h,selectedMode);
                    main.post(()->{if(token==generation&&running)accept(sample);});
                });
            },main);
        }catch(IllegalArgumentException e){image.recycle();stop("A janela mudou. Marque a área do gráfico.");}
    }
    private void accept(Reader.Sample s){
        checkHeat(power.getCurrentThermalStatus());
        if(!running)return;
        if(!hasWindowFocus()||!inRoom()){stop("Sala fechada.");return;}
        if(s==null){stop("Traçado insuficiente. Ajuste a Área ou o modo Linha/Velas.");return;}
        if(count>0&&(s.line!=samples[0].line||s.fingerprint==samples[count-1].fingerprint)){
            stop("Formato alterado ou imagem repetida. Rodada inconclusiva.");return;
        }
        samples[count++]=s;
        if(count<3){
            info.setText("Leitura "+count+"/3 · "+(s.line?"Linha":"Velas")+" · próxima em 5 s");
            main.postDelayed(tick,5000);return;
        }
        String result=Reader.describe(samples[0],samples[1],samples[2]);
        String clock=android.text.format.DateFormat.format("HH:mm:ss",System.currentTimeMillis()).toString();
        if(result.equals("Movimento inconclusivo")){
            stop(clock+" · 3/3 · "+result+"\nSem revisão. Nenhuma ordem enviada.");
            return;
        }
        // Only open a local review. Never simulate a trade tap or post an order.
        stop("Revisão · "+clock+" · 3/3 · "+result+"\nSem ordem. Confira ativo, valor e vencimento na IQ.");
        reviewing=true;
        area.setEnabled(false);format.setEnabled(false);
        info.setTextColor(MINT);read.setText("Fechar");
        main.postDelayed(clearReview,30000);
    }
    @Override protected void onResume(){
        super.onResume();foreground=true;
        power.addThermalStatusListener(getMainExecutor(),temperature);
        checkHeat(power.getCurrentThermalStatus());
        if(!hot){web.setVisibility(View.VISIBLE);web.onResume();web.resumeTimers();}
    }
    @Override protected void onPause(){
        foreground=false;power.removeThermalStatusListener(temperature);
        if(running||reviewing)stop("Pausado. Inicie uma nova rodada ao voltar.");
        web.onPause();web.pauseTimers();super.onPause();
    }
    @Override public void onConfigurationChanged(Configuration c){super.onConfigurationChanged(c);resetArea();}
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
                roi=new Rect(rect);hideCrop();info.setText("Área definida. Toque em Ler 3×. A confirmação é sua na IQ.");
            }
            return true;
        }
    }
}
