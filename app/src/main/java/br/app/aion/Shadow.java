package br.app.aion;

// Avaliação progressiva. A previsão é fixada antes de observar o desfecho.
final class Shadow {
    private final double[] weights = new double[4];
    private double[] input;
    private int original, candidate, started, valid, hits, baseline, changes;
    String begin(double[] features,int direction){
        input=null;
        if(features==null||features.length<4||Math.abs(direction)!=1)return "Sem amostra";
        double score=0;
        for(int i=0;i<4;i++){
            if(!Double.isFinite(features[i]))return "Amostra inválida";
            score+=features[i]*weights[i];
        }
        started++;
        input=features.clone();
        original=direction;
        candidate=score==0?direction:score>0?1:-1;
        return "Teste #"+started+" "+(candidate>0?"alta":"queda");
    }
    String finish(int actual,boolean expiry,long delay){
        double[] x=input;
        input=null;
        if(x==null||!expiry||delay<0||delay>2000||Math.abs(actual)!=1)
            return "Sem ajuste experimental";
        valid++;
        if(original==actual)baseline++;
        if(candidate==actual)hits++;
        else {
            double norm=1;
            for(int i=0;i<4;i++)norm+=x[i]*x[i];
            if(norm>1 && Double.isFinite(norm)){
                for(int i=0;i<4;i++)weights[i]+=actual*x[i]/norm;
                changes++;
            }
        }
        return "Teste #"+started+(candidate==actual?" acertou":" errou");
    }
    String report(){
        return "Teste visual IQ · cobertura "+valid+"/"+started+" · original "+baseline+
            " · inverso "+(valid-baseline)+" · experimental "+hits+" · ajustes "+changes;
    }
    String save(){
        String data=started+","+valid+","+baseline+","+hits+","+changes;
        for(double w:weights)data+=","+w;
        return data;
    }
    static Shadow load(String data){
        try{
            String[] p=data.split(",");
            Shadow s=new Shadow();
            s.started=Integer.parseInt(p[0]); s.valid=Integer.parseInt(p[1]);
            s.baseline=Integer.parseInt(p[2]); s.hits=Integer.parseInt(p[3]);
            s.changes=Integer.parseInt(p[4]);
            for(int i=0;i<4;i++){
                s.weights[i]=Double.parseDouble(p[i+5]);
                if(!Double.isFinite(s.weights[i]))return new Shadow();
            }
            return s;
        }catch(RuntimeException e){return new Shadow();}
    }
}
