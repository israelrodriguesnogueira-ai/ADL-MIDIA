package br.app.aion;
import java.nio.file.*;
public class Check {
 static Reader.Sample trace(int shift,int jump){
  int[] y=new int[92];
  for(int i=0;i<y.length;i++){
   int j=i+shift;y[i]=(int)(190-j*.62+8*Math.sin(j*.2)+5*Math.sin(j*.46));
   if(i>=89)y[i]-=jump;
  }
  return new Reader.Sample(true,y,y.length);
 }
 static Reader.Sample chart(int sign,int step,int shift){
  int w=640,h=260;int[] img=new int[w*h];
  for(int i=0;i<60;i++){
   int y=130-sign*((int)(i*1.15+9*Math.sin(i*.38)+4*Math.cos(i*.53))-35+(i==59?step*7:0));
   for(int x=15+i*10+shift;x<21+i*10+shift;x++)for(int k=-5;k<=5;k++)
      img[(y+k)*w+x]=i%2==0?0xff2bd475:0xffe83849;
  }
  return Reader.find(img,w,h,0,false);
 }
 static void lab(){
  for(int sign:new int[]{1,-1}){
   Reader.Sample x=chart(sign,0,0),y=chart(sign,1,2),z=chart(sign,2,4);
   ok(x!=null&&!x.line&&y!=null&&z!=null);
   ok(!Lab.motion(Lab.align(x,chart(sign,0,3))));
   ok(Lab.motion(Lab.align(x,y))&&Lab.motion(Lab.align(y,z)));
   double[] v=Lab.features(x,y,z);
   ok(v!=null&&new Lab.Model().predict(v)==sign);
   ok(Lab.align(x,chart(-sign,0,0))==null);
   System.out.println("Candles 3/3 "+Lab.direction(sign)+" OK");
  }
  LiveTrack track=new LiveTrack();
  track.add(trace(0,0));track.add(trace(0,0));track.add(null);ok(track.samples==1);
  for(int i=1;i<=12;i++)track.add(trace(i,i%2==0?10:-10));
  ok(track.matched>=4&&track.turns>0);
  double[] observed={.1,.9,.9,.1};track.refine(observed);
  ok(observed[2]<.9&&observed[1]<.9);
  System.out.println("Live OK "+track.summary());
  Lab.Model m=new Lab.Model();
  Reader.Sample source=trace(0,0);int[] edit=source.trace.clone();edit[4]+=12;
  ok(!source.sameTrace(new Reader.Sample(true,edit,edit.length)));
  ok(source.sameTrace(trace(0,0)));
  String state=m.save();
  Projection entry=new Projection("3/3 alta","pendente","sem resultado");
  for(String delivery:new String[]{"Sem clique","Retorno incerto","Clique solicitado"}){
   entry.delivery=delivery;entry.review="Medição interrompida";
   ok(entry.report().contains("3/3 alta")&&entry.report().contains(delivery));
   ok(state.equals(m.save()));
  }
  System.out.println("Projecao preservada e comparacao integral OK");
  Reader.Sample a=trace(0,0),b=trace(2,0),c=trace(4,4);
  double[] f=Lab.features(a,b,c);ok(f!=null);
  int forecast=m.predict(f);ok(forecast==1);
  Lab.Match up=Lab.align(c,trace(20,15)),down=Lab.align(c,trace(20,-40));
  ok(Lab.outcome(up,10)==1&&Lab.outcome(down,10)==-1);
  ok(Lab.outcome(up,2001)==0&&Lab.outcome(up,-1)==0);
  ok(Lab.align(c,c)==null&&Lab.align(c,frame(2,0))==null);
  ok(m.predict(new double[4])==0);
  String initial=m.save();
  m.settle(f,forecast,m.alternative(f),0);ok(m.invalid==1&&m.scored==0);
  for(int i=0;i<10;i++)m.settle(f,m.predict(f),m.alternative(f),-1);
  ok(m.phase==10&&m.predict(f)==1&&m.alternative(f)==-1);
  m=Lab.Model.load(m.save());
  double[] frozen=m.trial.clone();
  for(int i=0;i<10;i++){
   int prediction=m.predict(f),trial=m.alternative(f);
   ok(prediction==1&&trial==-1);
   m.settle(f,prediction,trial,i<8?-1:1);
   ok(java.util.Arrays.equals(frozen,m.trial));
  }
  ok(m.version==1&&m.predict(f)==-1&&m.validationN==10&&m.validationHits==2);
  ok(Lab.Model.load(m.save()).save().equals(m.save()));
  Lab.Model keep=Lab.Model.load(initial);
  for(int i=0;i<20;i++)keep.settle(f,keep.predict(f),keep.alternative(f),i<10?-1:1);
  ok(keep.version==0&&keep.scored==20&&keep.validationHits==10);
  System.out.println("Simulações OK: deslocamento, direção, prazo, registro, ajuste, validação e rejeição");
 }
 static void ok(boolean yes){if(!yes)throw new AssertionError();}
 static Reader.Sample frame(int mode,int offset){
  int w=600,h=240;
  int[] rgb=new int[w*h];
  for(int x=0;x<w;x++){
   int y=(int)(170-.2*x+4*Math.sin(x*.1))-offset;
   if(mode==1)for(int i=0;i<3;i++)rgb[(y+i)*w+x]=0xfffafbff;
   if(mode==2&&x%16<6)for(int i=0;i<25;i++)rgb[(h-y-i)*w+x]=x%32<6?0xff2bd475:0xffe83849;
   if(mode==3)rgb[50*w+x]=0xffffffff;
  }
  int[] turned=new int[rgb.length];
  for(int y=0;y<h;y++)for(int x=0;x<w;x++)turned[x*h+h-1-y]=rgb[y*w+x];
  Reader.Sample normal=Reader.find(rgb,w,h,0,false),side=Reader.find(turned,h,w,0,false);
  if(mode==0||mode==3)ok(normal==null&&side==null);
  else ok(normal!=null&&side!=null&&normal.line==(mode==1)&&normal.fingerprint==side.fingerprint);
  return Reader.analyze(rgb,w,h,0);
 }
 static Reader.Sample scaled(int gap,int sign,int step){
  int w=900,h=350,n=500/gap;
  int[] p=new int[w*h];
  for(int j=0;j<n;j++){
   int center=175-sign*((j*120/n)-60+(int)(10*Math.sin(12.*j/n))+(j==n-1?step*6:0));
   for(int x=110+j*gap;x<110+j*gap+Math.max(1,gap*2/3);x++)
    for(int y=center-5;y<=center+5;y++)p[y*w+x]=j%2==0?0xff2bd475:0xffe83849;
  }
  return Reader.find(p,w,h,2,false);
 }
 static void clarity(){
  ok(Reader.captureScale(400,180,false)==1f);
  ok(Reader.captureScale(2400,1080,false)==.5f);
  ok(Reader.captureScale(2400,1080,true)==.375f);
  for(int w:new int[]{270,400,600,900,1200}){
   int h=w/2;
   int[] p=new int[w*h];java.util.Arrays.fill(p,0x313654);
   for(int x=0;x<w;x++)for(int y=0;y<h/10+x/20;y++)p[y*w+x]=0xfdfdfd;
   for(int x=0;x<w;x++)p[w*(h/3)+x]=0x878899;
   ok(Reader.find(p,w,h,0,false)==null);
   for(int x=w/10;x<8*w/10;x++){
    int y=h*3/4-x/5+(int)(6*Math.sin(x*.075));
    p[y*w+x]=0x808199;
   }
   for(int mode=0;mode<=1;mode++){
    Reader.Sample s=Reader.find(p,w,h,mode,false);ok(s!=null&&s.line&&s.trend>0);
   }
   java.util.Arrays.fill(p,0x313654);
   for(int i=0;i<40;i++){
    int x=w/8+i*5,y=h/2-i;
    for(int dx=0;dx<2;dx++)for(int dy=0;dy<2;dy++)p[(y+dy)*w+x+dx]=i%2==0?0x40936a:0x9a5146;
   }
   if(w<=400){Reader.Sample c=Reader.find(p,w,h,0,false);ok(c!=null&&!c.line&&c.trend>0);}
  }
  System.out.println("Capture, flat grid, faint lines and compact bars OK");
 }
 public static void main(String[] a)throws Exception{
  clarity();
  for(int d:new int[]{-1,1}){
   for(int gap=2;gap<=36;gap++){
    Reader.Sample x=scaled(gap,d,0),y=scaled(gap,d,1),z=scaled(gap,d,2);
    if(Reader.shape(x)!=d||Reader.shape(y)!=d||Reader.shape(z)!=d)throw new AssertionError("spacing "+gap);
    double[] f=Lab.features(x,y,z);
    if(f==null||new Lab.Model().predict(f)!=d)throw new AssertionError("projection "+gap);
   }
   ok(Reader.context(scaled(3,d,0),scaled(12,d,1),scaled(32,d,2)).contains("3 leituras"));
   ok(Reader.context(scaled(3,d,0),scaled(12,d,1),scaled(32,-d,2)).startsWith("Oscila"));
  }
  System.out.println("70 sequences, both directions and zoom transitions OK");
  int[] scene=new int[600*300];
  ok(SurfaceMap.locate(scene,600,300)==null);
  int[] prev=null;
  for(int x:new int[]{480,30}){
    java.util.Arrays.fill(scene,0);
    for(int y=0;y<36;y++)for(int k=0;k<99;k++){
      scene[(y+120)*600+x+k]=0x20ef70;
      scene[(y+164)*600+x+k]=0xf73531;
    }
    int[] pair=SurfaceMap.locate(scene,600,300);
    ok(pair!=null&&pair[1]<pair[3]);
    if(prev!=null)ok(SurfaceMap.shifted(prev,pair));
    prev=pair;
  }
  System.out.println("Visual controls repositioned OK");
  ok(Lab.SAMPLE_MS*2==16000&&Lab.ROUND_MS==22000);
  ok(!Lab.expired(21999)&&Lab.expired(22000)&&Lab.expired(48000));
  ok(Lab.audit(-.01).contains("queda")&&Lab.audit(.01).contains("alta")&&Lab.audit(0).contains("empate"));
  System.out.println("Decision timing and audit OK");
  for(int level=0;level<=6;level++){
   long step=ThermalPolicy.interval(level);
   ok(step>0&&step<=8000&&ThermalPolicy.delay(level,24000)==step);
   ok(ThermalPolicy.delay(level,191)==191);
  }
  ok(ThermalPolicy.interval(0)==2000&&ThermalPolicy.interval(1)==4000&&ThermalPolicy.interval(2)==8000);
  long elapsed=0;
  for(int level:new int[]{0,1,2,2,2})elapsed+=ThermalPolicy.delay(level,24000-elapsed);
  ok(elapsed==24000&&ThermalPolicy.delay(2,191)==191);
  System.out.println("Thermal levels 0-6 and checkpoint scheduling OK");
  RetryWindow retries=new RetryWindow();ok(!retries.preserve(0));
  for(int stage=1;stage<=2;stage++){retries.reset();for(int t=1;t<=3;t++)ok(retries.preserve(stage));ok(!retries.preserve(stage));}
  ok(!retries.preserve(3));System.out.println("Retencao de amostra 1 e 2 OK");
  lab();
  ok(frame(0,0)==null&&frame(3,0)==null);
  for(int i=1;i<=2;i++){
   Reader.Sample s=frame(i,0),b=frame(i,2),c=frame(i,4);
   ok(s!=null&&b!=null&&c!=null&&s.line==(i==1));
   ok(s.fingerprint==frame(i,0).fingerprint&&s.fingerprint!=b.fingerprint);
   String r=Reader.describe(s,b,c);
   System.out.println(r+" "+c.n);ok(r.equals(i==1?"Alta observada":"Queda observada"));
  }
  if(a.length>0){
   byte[] img=Files.readAllBytes(Path.of(a[0]));int w=500,h=194;int[] rgb=new int[w*h];
   for(int y=0;y<h;y++)for(int x=0;x<w;x++){
    int k=((441+y)*1080+182+x)*4;
    rgb[y*w+x]=(img[k]&255)<<16|(img[k+1]&255)<<8|(img[k+2]&255);
   }
   Reader.Sample s=Reader.analyze(rgb,w,h,0);ok(s!=null&&s.line);System.out.println("Foto: "+s.n+" pontos");
  }
 }
}
