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
        int tail=2;
        final int[] trace;
        Sample(boolean isLine, int[] y, int count) {
            line=isLine; n=count;
            trace=Arrays.copyOf(y,n);
            int k=Math.max(3,n/5);
            trend=mean(y,0,k)-mean(y,n-k,n);
            recent=mean(y,n-6,n-3)-mean(y,n-3,n);
            double variation=0;
            for(int i=1;i<n;i++) variation+=Math.abs(y[i]-y[i-1]);
            noise=variation/(n-1);
            fingerprint=Arrays.hashCode(trace);
        }
        boolean sameTrace(Sample other){return line==other.line&&Arrays.equals(trace,other.trace);}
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
        Sample original=linePass(p,w,h,false);
        return original!=null?original:linePass(p,w,h,true);
    }
    // Recover dim neutral strokes only where they contrast with their local background.
    static boolean stroke(int[] p,int w,int h,int x,int y,boolean dim){
        int c=p[y*w+x];
        if(!dim)return bright(c);
        if(y<3||y+3>=h)return false;
        if(x>=10&&x+10<w&&p[y*w+x-10]==c&&p[y*w+x+10]==c)return false;
        int r=(c>>16)&255,g=(c>>8)&255,b=c&255;
        if(Math.min(r,Math.min(g,b))<82||Math.max(r,Math.max(g,b))-Math.min(r,Math.min(g,b))>68)return false;
        int u=p[(y-3)*w+x],v=p[(y+3)*w+x];
        return r+g+b>=84+Math.max(((u>>16)&255)+((u>>8)&255)+(u&255),((v>>16)&255)+((v>>8)&255)+(v&255));
    }
    static Sample linePass(int[] p,int w,int h,boolean dim) {
        ArrayList<Segment> nearby=new ArrayList<>();
        Segment best=null;
        for(int x=0;x<w;x++){
            for(int k=nearby.size()-1;k>=0;k--) if(x-nearby.get(k).x>3) nearby.remove(k);
            for(int y=0;y<h;y++){
                if(!stroke(p,w,h,x,y,dim))continue;
                int lo=y;
                while(y+1<h&&stroke(p,w,h,x,y+1,dim))y++;
                if(y-lo>h*.4||lo==0||y==h-1)continue;
                Segment prev=null;
                for(Segment q:nearby)if(q.x!=x &&
                    Math.max(lo-q.end,q.top-y)<=2*(x-q.x)+1 &&
                    (prev==null||q.n>prev.n))prev=q;
                Segment v=new Segment(x,lo,y,prev);
                nearby.add(v);
                if(best==null||v.n>best.n)best=v;
            }
        }
        if(best==null||best.n<Math.max(44,w*(dim?.36:.24))||best.x<w*.4)return null;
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
    // Keep horizontal distance between candles. Missing columns must not shift all later samples.
    static Sample candles(int[] p,int w,int h){
        Sample original=bars(p,w,h,false);
        if(original!=null||w>600)return original;
        return bars(p,w,h,true);
    }
    static Sample bars(int[] p,int w,int h,boolean compact){
        int[] center=new int[w]; Arrays.fill(center,-1);
        int gap=Math.max(16,w/28),first=-1,last=-1,start=0,stop=-1,weight=0,best=0;
        for(int x=0;x<w;x++){
            int top=h,end=-1;
            for(int y=0;y<h;y++){
                int c=p[y*w+x],r=(c>>16)&255,g=(c>>8)&255,b=c&255;
                if((compact&&((g>90&&g>r+32&&g>b+18)||(r>115&&r>g+42&&r>b+35)))||(g>90&&g>r+45&&g>b+35)||(r>130&&r>g+65&&r>b+60)){
                    top=Math.min(top,y); end=y;
                }
            }
            if(end-top<(compact?1:2)||end-top>h*.45)continue;
            // A toolbar stripe and a plot can overlap in x while being far apart in y.
            if(first<0||x-last>gap||Math.abs((top+end)/2-center[last])>Math.max(24,h*.32)){first=x;weight=0;}
            center[x]=(top+end)/2;last=x;weight++;
            if(weight>best){best=weight;start=first;stop=x;}
        }
        if(stop-start<Math.max(48,w/4)||best<25)return null;
        int[] y=new int[w];int n=0,groups=0;
        for(int i=start;i<=stop;){
            if(center[i]<0){i++;continue;}
            int j=i;while(j<=stop&&center[j]>=0)j++;
            if(j-i>=1)groups++;
            i=j;
        }
        if(compact&&(groups<12||best<30))return null;
        if(groups<10||(best<groups*1.25&&groups<20))return null;
        // Median filter then interpolate only within the continuous run.
        int[] smooth=center.clone();
        for(int i=start+1;i<stop;i++){
            int a=center[i-1],b=center[i],c=center[i+1];
            if(a>=0&&b>=0&&c>=0)smooth[i]=Math.max(Math.min(a,b),Math.min(Math.max(a,b),c));
        }
        for(int i=start+1;i<stop;i++){
            if(smooth[i]>=0)continue;
            int j=i;while(smooth[j]<0)j++;
            int left=i-1;
            for(;i<j;i++)smooth[i]=smooth[left]+(smooth[j]-smooth[left])*(i-left)/(j-left);
        }
        for(int i=stop;i>=start;i-=4)y[n++]=smooth[i];
        for(int i=0;i<n/2;i++){int t=y[i];y[i]=y[n-1-i];y[n-1-i]=t;}
        Sample result=new Sample(false,y,n);
        result.tail=Math.max(2,Math.min(14,(stop-start+4*groups-1)/(4*groups)));
        return result;
    }
    static Sample analyze(int[] pixels,int w,int h,int mode){
        if(mode==0){
            Sample bars=candles(pixels,w,h);
            if(bars!=null)return bars;
            return line(pixels,w,h);
        }
        return mode==1?line(pixels,w,h):candles(pixels,w,h);
    }
    // In a tall window IQ can render its landscape layout clockwise.
    static int[] straighten(int[] p,int w,int h){
        if(w>=h)return p;
        int[] out=new int[p.length];
        for(int y=0;y<h;y++)for(int x=0;x<w;x++)out[(w-1-x)*h+y]=p[y*w+x];
        return out;
    }
    static float captureScale(int width,int height,boolean warm){
        return Math.min(1f,Math.min((warm?900f:1200f)/Math.max(width,height),
            (warm?540f:675f)/Math.min(width,height)));
    }
    static Sample find(int[] p,int width,int height,int mode,boolean manual){
        if(mode==0&&!manual){
            Sample bars=find(p,width,height,2,false);
            return bars!=null?bars:find(p,width,height,1,false);
        }
        int[] frame=straighten(p,width,height);
        int w=Math.max(width,height),h=Math.min(width,height);
        if(manual)return analyze(frame,w,h,mode);
        if(w<180||h<90)return null;
        // Find a continuous plot across the whole room before trying the compact layout.
        // Retry on the plot interior when headers or edge controls distort the trace.
        Sample wide=analyze(frame,w,h,mode);
        if(mode!=1 && (wide==null || !wide.line || wide.n*4<w*.30)){
            int left=w*12/100,top=h*19/100,right=w*82/100,bottom=h*87/100;
            boolean edge=wide==null||wide.line;
            if(!edge)for(int i=0;i<wide.n;i++){
                int v=wide.trace[i];
                if(v<top||v>bottom||(i>0&&Math.abs(v-wide.trace[i-1])>h*.10)){edge=true;break;}
            }
            if(edge){
                int width2=right-left;
                int[] interior=new int[width2*(bottom-top)];
                for(int j=top;j<bottom;j++)System.arraycopy(frame,j*w+left,interior,(j-top)*width2,width2);
                Sample inner=candles(interior,width2,bottom-top);
                if(inner!=null && inner.n>=16 && inner.noise<h*.12){
                    for(int i=0;i<inner.n;i++)inner.trace[i]+=top;
                    Sample adjusted=new Sample(false,inner.trace,inner.n);
                    adjusted.tail=inner.tail;return adjusted;
                }
            }
        }
        if(wide!=null&&wide.line&&wide.n*4>=w*.30)return wide;
        if(wide!=null&&!wide.line&&wide.n>=12&&wide.noise<h*.18)return wide;
        int x=w*14/100,y=h*19/100,cw=w*64/100,ch=h*70/100;
        int[] plot=new int[cw*ch];
        for(int i=0;i<ch;i++)System.arraycopy(frame,(y+i)*w+x,plot,i*cw,cw);
        Sample s=analyze(plot,cw,ch,mode);
        if(s!=null&&s.line&&s.n*4<cw*.40)return null;
        return s;
    }
    // Compare within each frame so a zoom change cannot create artificial price movement.
    static int shape(Sample s){
        if(s==null||s.line||s.n<12)return 0;
        int k=Math.max(2,s.n/6);
        double first=Sample.mean(s.trace,0,k),last=Sample.mean(s.trace,s.n-k,s.n);
        double prior=Sample.mean(s.trace,s.n-2*k,s.n-k);
        double tolerance=Math.max(2,1.5*s.noise);
        if(Math.abs(first-last)<=tolerance||Math.signum(first-last)*(prior-last)<-tolerance)return 0;
        return first>last?1:-1;
    }
    static String context(Sample a,Sample b,Sample c){
        int d=shape(c);
        if(d==0||shape(a)!=d||shape(b)!=d)return "Oscilação ou mudança de direção";
        return d>0?"Alta observada nas 3 leituras":"Queda observada nas 3 leituras";
    }
    static String describe(Sample a,Sample b,Sample c){
        double d=Math.signum(c.trend);
        if(d==0||Math.abs(c.trend)<=2*c.noise||Math.signum(c.recent)!=d||
           (Math.signum(a.trend)!=d&&Math.signum(b.trend)!=d))return "Movimento inconclusivo";
        return d>0?"Alta observada":"Queda observada";
    }
}

// Visual measurements only. Never use screen pixels as quoted market prices.
final class Lab {
    static final int BLOCK=10;
    static final long SAMPLE_MS=8000, ROUND_MS=22000;
    static boolean expired(long elapsed){return elapsed>=ROUND_MS;}
    static String audit(double score){
        String side=score==0?"empate":direction(score>0?1:-1);
        return String.format(java.util.Locale.ROOT,"%s · pontuação %+.4f",side,score);
    }
    static final class Match {
        double error=Double.POSITIVE_INFINITY,delta,gain=1;
        int shift;
    }
    // Fit the shared history to account for scrolling and vertical rescaling.
    // Exclude both endpoints from the fit so the target is never an anchor.
    static Match align(Reader.Sample a,Reader.Sample b){
        Match direct=alignShared(a,b);
        if(direct!=null||a==null||b==null||a.line||b.line||a.sameTrace(b))return direct;
        // A viewport resize can change the pixels between candles. Retry only
        // with nearby horizontal scales and require an unambiguous direction.
        Match best=null;
        for(double scale:new double[]{.85,.90,.95,1.05,1.10,1.15}){
            int count=1+(int)((a.n-1)*scale);
            if(count<9)continue;
            int[] y=new int[count];
            for(int i=0;i<count;i++){
                double x=a.n-1-(count-1-i)/scale;
                int left=(int)x;
                double fraction=x-left;
                y[i]=(int)Math.round(a.trace[left]*(1-fraction)+a.trace[Math.min(a.n-1,left+1)]*fraction);
            }
            Reader.Sample resized=new Reader.Sample(false,y,count);
            resized.tail=Math.max(2,(int)Math.ceil(a.tail*scale));
            Match candidate=alignShared(resized,b);
            if(candidate==null||candidate.error>Math.max(2.5,Math.min(4,b.noise)))continue;
            if(best!=null&&Math.signum(candidate.delta)!=Math.signum(best.delta)&&
                Math.abs(candidate.delta-best.delta)>Math.max(3,2*Math.max(candidate.error,best.error)))return null;
            if(best==null||candidate.error<best.error)best=candidate;
        }
        return best;
    }
    private static Match alignShared(Reader.Sample a,Reader.Sample b){
        if(a==null||b==null||a.line!=b.line||a.sameTrace(b))return null;
        int min=Math.min(a.n,b.n),required=Math.max(a.line?22:9,(int)(min*.48));
        Match best=new Match();
        double[] loss=new double[a.n+b.n+1];Arrays.fill(loss,Double.POSITIVE_INFINITY);
        for(int k=3-b.n;k<a.n;k++){
            int lo=Math.max(0,-k),hi=Math.min(b.n-b.tail,a.n-a.tail-k),n=hi-lo;
            if(n<required||b.n-a.n+k< -1)continue;
            double sx=0,sy=0,xx=0,xy=0,yy=0;
            for(int i=lo;i<hi;i++){
                double x=a.trace[i+k],y=b.trace[i];
                sx+=x;sy+=y;xx+=x*x;xy+=x*y;yy+=y*y;
            }
            xx-=sx*sx/n;xy-=sx*sy/n;yy-=sy*sy/n;
            if(xx<9*n||yy<9*n||xy<=0||xy*xy<.90*xx*yy)continue;
            double gain=xy/xx,offset=(sy-gain*sx)/n;
            if(gain<.45||gain>2.2)continue;
            double err=Math.sqrt(Math.max(0,yy-xy*gain)/n);
            if(err>Math.max(3,Math.min(7,b.noise*1.25)))continue;
            loss[k+b.n]=err;
            if(err<best.error){
                best.error=err;best.shift=k;best.gain=gain;
                best.delta=gain*a.trace[a.n-1]+offset-b.trace[b.n-1];
            }
        }
        if(!Double.isFinite(best.error))return null;
        for(int i=0;i<loss.length;i++)
            if(Math.abs(i-b.n-best.shift)>2&&loss[i]<=best.error+.35)return null;
        return best;
    }
    static double unit(double v){return Math.max(-1,Math.min(1,v));}
    static double[] features(Reader.Sample a,Reader.Sample b,Reader.Sample c){
        Match first=align(a,b),second=align(b,c);
        return features(a,b,c,first,second);
    }
    static boolean motion(Match m){
        return m!=null&&Math.abs(m.delta)>Math.max(1,m.error*1.5);
    }
    static double[] features(Reader.Sample a,Reader.Sample b,Reader.Sample c,Match first,Match second){
        if(first==null||second==null)return null;
        double noise=Math.max(1,(a.noise*first.gain*second.gain+b.noise*second.gain+c.noise)/3);
        int low=Integer.MAX_VALUE,high=Integer.MIN_VALUE;
        for(int y:c.trace){low=Math.min(low,y);high=Math.max(high,y);}
        double position=(high+low-2.0*c.trace[c.n-1])/Math.max(1,high-low);
        return new double[]{unit((a.trend*first.gain*second.gain+b.trend*second.gain+c.trend)/(24*noise)),
          unit((first.delta*second.gain+second.delta)/(5*noise)),unit(c.recent/(3*noise)),position};
    }
    static int outcome(Match m,long lateness){
        if(m==null||lateness<0||lateness>2000||Math.abs(m.delta)<=Math.max(2,2*m.error))return 0;
        return m.delta>0?1:-1;
    }
    static String direction(int d){return d==0?"sem projeção":d>0?"alta":"queda";}
    static class Model {
        double[] active={.35,.3,.2,.15},trial=active.clone();
        int scored,hits,skipped,invalid,phase,baseWins,trialWins,version,validationN,validationHits;
        static double score(double[] weights,double[] f){
            double s=0;for(int i=0;i<4;i++)s+=weights[i]*f[i];return s;
        }
        int predict(double[] f){
            double s=score(active,f);return Math.abs(s)<.18?0:s>0?1:-1;
        }
        int alternative(double[] f){return score(trial,f)>0?1:-1;}
        String stage(){return (phase<BLOCK?"Ajuste ":"Validação ")+(phase%BLOCK+1)+"/"+BLOCK;}
        String settle(double[] f,int forecast,int alt,int actual){
            if(forecast==0){skipped++;return "Sem projeção";}
            if(actual==0){invalid++;return "Sem desfecho visual";}
            scored++;if(actual==forecast)hits++;
            String result=forecast==actual?"Acerto":"Erro";
            if(phase<BLOCK){
                double gradient=actual-Math.tanh(score(trial,f));
                for(int i=0;i<4;i++)trial[i]=unit(trial[i]+.12*gradient*f[i]);
            }else{
                validationN++;
                if(actual==forecast){baseWins++;validationHits++;}
                if(actual==alt)trialWins++;
            }
            if(++phase==2*BLOCK){
                boolean change=trialWins>baseWins&&trialWins>=7;
                result+=" · atual "+baseWins+"/10, teste "+trialWins+"/10";
                if(change){active=trial.clone();version++;result+=" · troca para v"+version;}
                else result+=" · mantido v"+version;
                trial=active.clone();phase=baseWins=trialWins=0;
            }
            return result;
        }
        String summary(){
            return "v"+version+" · "+stage()+" · "+hits+" acertos / "+(scored-hits)+" erros"+
             (scored==0?"":" ("+Math.round(100.0*hits/scored)+"%)")+"\nValidação da regra ativa "+validationHits+"/"+validationN+
             " · Sem desfecho visual "+invalid+" · Puladas "+skipped;
        }
        String save(){
            StringBuilder s=new StringBuilder();
            for(int x:new int[]{scored,hits,skipped,invalid,phase,baseWins,trialWins,version,validationN,validationHits})s.append(x).append(",");
            for(double x:active)s.append(x).append(",");
            for(double x:trial)s.append(x).append(",");
            return s.toString();
        }
        static Model load(String s){
            Model m=new Model();if(s.isEmpty())return m;
            String[] a=s.split(",");int i=0;
            m.scored=Integer.parseInt(a[i++]);m.hits=Integer.parseInt(a[i++]);
            m.skipped=Integer.parseInt(a[i++]);m.invalid=Integer.parseInt(a[i++]);
            m.phase=Integer.parseInt(a[i++]);m.baseWins=Integer.parseInt(a[i++]);
            m.trialWins=Integer.parseInt(a[i++]);m.version=Integer.parseInt(a[i++]);
            m.validationN=Integer.parseInt(a[i++]);m.validationHits=Integer.parseInt(a[i++]);
            for(int j=0;j<4;j++)m.active[j]=Double.parseDouble(a[i++]);
            for(int j=0;j<4;j++)m.trial[j]=Double.parseDouble(a[i++]);
            return m;
        }
    }
}

final class RetryWindow {
    private int misses;
    void reset(){misses=0;}
    boolean preserve(int count){return count>0&&count<3&&++misses<=3;}
}

// The immutable prediction cannot be overwritten by a delivery failure or a missing result.
final class Projection {
    final String signal;
    String delivery,review;
    Projection(String signal,String delivery,String review){
        this.signal=signal;this.delivery=delivery;this.review=review;
    }
    String report(){
        return signal.isEmpty()?"":signal+"\nExecução · "+delivery+"\nConferência · "+review;
    }
}

// Bounded rolling summary. Never stores screenshots.
final class LiveTrack {
    Reader.Sample previous;
    int samples,matched,turns,sign;
    double net,path;
    void add(Reader.Sample s){
        if(s==null||previous!=null&&s.sameTrace(previous))return;
        samples++;
        Lab.Match m=Lab.align(previous,s);
        if(Lab.motion(m)){
            double change=Lab.unit(m.delta/(3*Math.max(1,s.noise)));
            int next=change>0?1:-1;
            if(sign!=0&&next!=sign)turns++;
            sign=next;matched++;net+=change;path+=Math.abs(change);
        }
        previous=s;
    }
    void refine(double[] f){
        if(f==null||matched<4||path<=0)return;
        // Soften recent impulse after reversals, keeping original weights intact.
        double efficiency=net/path;
        f[1]=.8*f[1]+.2*efficiency;
        f[2]*=.75+.25*Math.abs(efficiency);
    }
    String summary(){return samples+" traçados · "+matched+" movimentos · "+turns+" inversões";}
}

// Android PowerManager thermal status values, not degrees.
final class ThermalPolicy {
    static long interval(int status){return status>=2?8000L:status==1?4000L:2000L;}
    static long delay(int status,long remaining){return Math.max(1,Math.min(interval(status),remaining));}
}

// Pixel evidence only. Never used as a tap target.
final class SurfaceMap {
    static int tint(int c){
        int r=c>>16&255,g=c>>8&255,b=c&255;
        return g>112&&g>r+40&&g>b+18?1:r>145&&r>g+55&&r>b+48?-1:0;
    }
    static int[] locate(int[] pixels,int w,int h){
        int cols=w/3,rows=h/3;
        if(cols<24||rows<24)return null;
        byte[] labels=new byte[cols*rows];
        int[] queue=new int[labels.length];
        for(int y=0;y<rows;y++)for(int x=0;x<cols;x++)
            labels[y*cols+x]=(byte)tint(pixels[(3*y+1)*w+3*x+1]);
        ArrayList<int[]> blocks=new ArrayList<>();
        int[] moves={1,-1,cols,-cols};
        for(int i=0;i<labels.length;i++){
            int color=labels[i];if(color==0)continue;
            int left=cols,right=0,top=rows,bottom=0,end=1;
            queue[0]=i;labels[i]=0;
            for(int j=0;j<end;j++){
                int k=queue[j],x=k%cols,y=k/cols;
                left=Math.min(left,x);right=Math.max(right,x);
                top=Math.min(top,y);bottom=Math.max(bottom,y);
                for(int d:moves){
                    int z=k+d;
                    if(z<0||z>=labels.length||labels[z]!=color||Math.abs(z%cols-x)>1)continue;
                    queue[end++]=z;labels[z]=0;
                }
            }
            int a=right-left+1,b=bottom-top+1;
            if(Math.max(a,b)<Math.max(9,Math.min(rows,cols)/8)||Math.min(a,b)<Math.max(4,Math.min(rows,cols)*.055)||
               Math.max(a,b)>6*Math.min(a,b)||end<.5*a*b||a*b>labels.length*.12)continue;
            blocks.add(new int[]{color,(left+right)*50/cols,(top+bottom)*50/rows,a,b});
        }
        int[] match=null;
        for(int[] u:blocks)for(int[] d:blocks){
            if(u[0]!=1||d[0]!=-1||Math.abs(u[3]-d[3])>.32*u[3]||Math.abs(u[4]-d[4])>.32*u[4])continue;
            int dx=Math.abs(u[1]-d[1])*cols/100,dy=Math.abs(u[2]-d[2])*rows/100;
            if(!((dx<=u[3]*.35&&dy<=u[4]*2)||(dy<=u[4]*.35&&dx<=u[3]*2)))continue;
            if(match!=null)return null;
            match=new int[]{u[1],u[2],d[1],d[2]};
        }
        return match;
    }
    static boolean shifted(int[] a,int[] b){
        if(a!=null&&b!=null)for(int i=0;i<4;i++)if(Math.abs(a[i]-b[i])>4)return true;
        return false;
    }
    static String describe(int[] a){
        return a==null?"Par visual indefinido":"Centros (%) · verde "+a[0]+","+a[1]+" · vermelho "+a[2]+","+a[3];
    }
}
