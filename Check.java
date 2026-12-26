package br.app.aion;
import java.nio.file.*;
public class Check {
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
 public static void main(String[] a)throws Exception{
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
