package br.app.aion;
class Integration {
 public static void main(String[] args){
  for(int sign:new int[]{-1,1})for(long delay:new long[]{-1,0,2000,2001})for(boolean iq:new boolean[]{false,true})for(int movement:new int[]{0,2,5}){
   Shadow s=new Shadow();Lab.Match m=new Lab.Match();m.error=1;m.delta=sign*movement;
   s.begin(new double[]{1,1,1,1},1);
   s.finish(Lab.outcome(m,delay),iq,delay);
   boolean ok=iq&&delay>=0&&delay<=2000&&movement==5;
   if(!s.save().startsWith(!ok?"1,0,0,0,0,":sign==1?"1,1,1,1,0,":"1,1,0,0,1,"))throw new AssertionError(s.save());
  }
  if(Lab.outcome(null,0)!=0||ThermalPolicy.delay(2,750)!=750)throw new AssertionError();
  System.out.println("48 combinações + quadro ausente + espera térmica OK");
 }
}
