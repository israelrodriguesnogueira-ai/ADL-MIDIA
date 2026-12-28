package br.app.aion;
class Check {
 public static void main(String[] args){
  Shadow s=Shadow.load("");
  double[] x={1,1,1,1};
  if(!s.begin(x,1).endsWith("alta"))throw new AssertionError();
  s.finish(-1,true,10);
  s=Shadow.load(s.save());
  if(!s.begin(x,1).endsWith("queda"))throw new AssertionError();
  s.finish(-1,true,100);
  s.finish(-1,true,100);
  s.begin(x,1);s.finish(1,false,0);
  s.begin(x,1);s.finish(1,true,2001);
  s.begin(x,1);s.finish(0,true,0);
  s.begin(x,1);s=Shadow.load(s.save());s.finish(1,true,0);
  if(!s.save().startsWith("6,2,0,1,1,"))throw new AssertionError(s.save());
  String saved=s.save();
  if(!Shadow.load(saved).save().equals(saved))throw new AssertionError("persistência");
  s.begin(new double[]{Double.NaN,1,1,1},1);
  s.finish(1,true,0);
  if(!saved.equals(s.save()))throw new AssertionError("entrada inválida");
  System.out.println(s.report());
 }
}

