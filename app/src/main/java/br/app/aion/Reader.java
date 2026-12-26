package br.app.aion;

import java.util.ArrayList;
import java.util.Arrays;

/** Processes a detected or manually selected plot area, with y increasing downwards. */
final class Reader {
    static class Sample {
        final boolean line;
        final int n;
        final double trend, recent, noise;
        final int fingerprint;
        Sample(boolean isLine, int[] y, int count) {
            line=isLine; n=count;
            int k=Math.max(3,n/5);
            trend=mean(y,0,k)-mean(y,n-k,n);
            recent=mean(y,n-6,n-3)-mean(y,n-3,n);
            double variation=0;
            for(int i=1;i<n;i++) variation+=Math.abs(y[i]-y[i-1]);
            noise=variation/(n-1);
            fingerprint=Arrays.hashCode(Arrays.copyOfRange(y,n-10,n));
        }
        static double mean(int[] a,int from,int to){
            double s=0;
            for(int i=from;i<to;i++)s+=a[i];
            return s/(to-from);
        }
    }
    static boolean bright(int c){
        int r=(c>>16)&255,g=(c>>8)&255,b=c&255;
        return r>=135 && g>=144 && b>=140 &&
            Math.max(r,Math.max(g,b))-Math.min(r,Math.min(g,b))<96;
    }
    static class Segment {
        final int x,top,end,n;
        final Segment prev;
        Segment(int x,int top,int end,Segment prev){
            this.x=x; this.top=top; this.end=end; this.prev=prev;
            n=prev==null?1:prev.n+1;
        }
    }
    static Sample line(int[] p,int w,int h) {
        ArrayList<Segment> nearby=new ArrayList<>();
        Segment best=null;
        for(int x=0;x<w;x++){
            for(int k=nearby.size()-1;k>=0;k--) if(x-nearby.get(k).x>3) nearby.remove(k);
            for(int y=0;y<h;y++){
                if(!bright(p[y*w+x]))continue;
                int lo=y;
                while(y+1<h&&bright(p[(y+1)*w+x]))y++;
                if(y-lo>h*.4)continue;
                Segment prev=null;
                for(Segment q:nearby)if(q.x!=x &&
                    Math.max(lo-q.end,q.top-y)<=2*(x-q.x)+1 &&
                    (prev==null||q.n>prev.n))prev=q;
                Segment v=new Segment(x,lo,y,prev);
                nearby.add(v);
                if(best==null||v.n>best.n)best=v;
            }
        }
        if(best==null||best.n<Math.max(44,w*.24)||best.x<w*.4)return null;
        int[] ys=new int[best.n];
        Segment q=best;
        for(int i=ys.length-1;i>=0;i--){ys[i]=(q.top+q.end)/2;if(i>0)q=q.prev;}
        if(best.n<(best.x-q.x)*.82)return null;
        int last=ys.length-1,j=last;
        while(j>0&&Math.abs(ys[j-1]-ys[last])<=1)j--;
        if(last-j>32)last=j;
        int n=0,min=h,max=0,moving=0;
        for(int i=0;i+3<=last;i+=4){
            int[] group={ys[i],ys[i+1],ys[i+2],ys[i+3]};
            Arrays.sort(group); int mid=group[2];
            min=Math.min(mid,min);max=Math.max(mid,max);
            if(n>0&&Math.abs(ys[n-1]-mid)>=1)moving++;
            ys[n++]=mid;
        }
        if(n<10||max-min<6||moving<Math.max(4,n*.09))return null;
        return new Sample(true,ys,n);
    }
    static Sample candles(int[] p,int w,int h){
        int[] ys=new int[w],group=new int[w];
        int n=0,k=0;
        for(int x=0;x<=w;x++){
            int top=h,end=-1;
            if(x<w)for(int y=0;y<h;y++){
                int c=p[y*w+x],r=(c>>16)&255,g=(c>>8)&255,b=c&255;
                if((g>90&&g>r+45&&g>b+35)||(r>130&&r>g+65&&r>b+60)){
                    top=Math.min(top,y);end=y;
                }
            }
            if(end-top>=2&&end-top<=h*.5)group[k++]=(top+end)/2;
            else {
                if(k>=2&&k<w*.075){Arrays.sort(group,0,k);ys[n++]=group[k/2];}
                k=0;
            }
        }
        return n>=10?new Sample(false,ys,n):null;
    }
    static Sample analyze(int[] pixels,int w,int h,int mode){
        Sample s=mode==2?null:line(pixels,w,h);
        return s==null&&mode!=1?candles(pixels,w,h):s;
    }
    // In a tall window IQ can render its landscape layout clockwise.
    static int[] straighten(int[] p,int w,int h){
        if(w>=h)return p;
        int[] out=new int[p.length];
        for(int y=0;y<h;y++)for(int x=0;x<w;x++)out[(w-1-x)*h+y]=p[y*w+x];
        return out;
    }
    static Sample find(int[] p,int width,int height,int mode,boolean manual){
        int[] frame=straighten(p,width,height);
        int w=Math.max(width,height),h=Math.min(width,height);
        if(manual)return analyze(frame,w,h,mode);
        if(w<180||h<90)return null;
        // Search inside the chart, excluding the account, sidebar, time axis and order panel.
        int x=w*14/100,y=h*19/100,cw=w*64/100,ch=h*70/100;
        int[] plot=new int[cw*ch];
        for(int i=0;i<ch;i++)System.arraycopy(frame,(y+i)*w+x,plot,i*cw,cw);
        Sample s=analyze(plot,cw,ch,mode);
        if(s!=null&&s.line&&s.n*4<cw*.40)return null;
        return s;
    }
    static String describe(Sample a,Sample b,Sample c){
        double d=Math.signum(c.trend);
        if(d==0||Math.abs(c.trend)<=2*c.noise||Math.signum(c.recent)!=d||
           (Math.signum(a.trend)!=d&&Math.signum(b.trend)!=d))return "Movimento inconclusivo";
        return d>0?"Alta observada":"Queda observada";
    }
}
