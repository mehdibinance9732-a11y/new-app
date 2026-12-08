package ir.harvest;

import java.util.*;
/** Cases that broke version 1.0. Synthetic; run as part of the self-test. */
final class Regression {
  static final int V=Frame.VISIBLE, S=Frame.SCROLLABLE;
  static int fails;
  static StringBuilder log;
  private Regression(){}
  static void check(String n, boolean ok, String d){ if(!ok) fails++; log.append(ok?"PASS ":"FAIL ").append(n).append(ok?"":"  -> "+(d.length()>170?d.substring(0,170):d)).append('\n'); }
  static Frame base(String pkg){ Frame f=new Frame(); f.pkg=pkg; f.w=540; f.h=1200; f.add(-1,"FrameLayout","",0,0,540,1200,V); return f; }
  static int box(Frame f,int p,String c,int t,int b,int fl){ f.add(p,c,"",0,t,540,b,V|fl); return f.nodes.size()-1; }
  static void tx(Frame f,int p,String s,int l,int t,int r){ f.add(p,"TextView",s,l,t,r,t+20,V); }
  static String csv(Engine e){ StringBuilder s=new StringBuilder(); for(Export.Table t:Export.tables(e,new Profile())) s.append(Export.csv(t)); return s.toString(); }
  static Export.Table first(Engine e){ return Export.tables(e,new Profile()).get(0); }
  static void card(Frame f,int list,int i,int y){ int c=box(f,list,"ViewGroup",y,y+120,0); tx(f,c,"کالای شماره "+i,200,y+10,500); tx(f,c,"62600000000"+(10+i),300,y+40,500); tx(f,c,"موجودی : "+i,20,y+40,120); tx(f,c,(1000+i)+" ریال",20,y+80,120); }
  static int run(StringBuilder out){
    log=out; fails=0;
    // 1 right-aligned wrap_content table cells
    Frame f=base("t"); int list=box(f,0,"RecyclerView",100,1100,S);
    String[] g={"آب","مایع شوینده منسوجات و لباس","نان","محصولات پروتئینی خام منجمد","چای","وسایل بهداشتی"};
    for(int i=0;i<6;i++){ int y=110+i*80, r=box(f,list,"Row",y,y+70,0); tx(f,r,g[i],530-g[i].length()*8,y+20,530); tx(f,r,"برند"+i,260,y+20,300); tx(f,r,""+(1000+i),20,y+20,80); }
    Engine e=new Engine(); e.add(f); check("table: variable-width cells stay in one column", first(e).heads.size()==3, first(e).heads.toString());
    // 2 label with no value next to a barcode
    f=base("t"); list=box(f,0,"RecyclerView",100,1100,S);
    for(int i=0;i<3;i++){ int y=110+i*130, c=box(f,list,"V",y,y+120,0); tx(f,c,"نام کالا "+i,200,y+10,500); tx(f,c,"626000000001"+i,270,y+40,405); tx(f,c,"درصد ضایعات :",50,y+40,180); }
    e=new Engine(); e.add(f); String s=csv(e); check("empty label must not steal the barcode", s.contains("\"6260000000010\",\"\""), s);
    // 3 ViewPager around the list
    e=new Engine(); for(int k=0;k<=8;k+=2){ f=base("t"); int pg=box(f,0,"ViewPager",100,1100,S); tx(f,pg,"سربرگ ثابت",200,110,400); list=box(f,pg,"RecyclerView",300,1100,S);
      for(int i=k;i<k+6;i++){int y=300+(i-k)*130; card(f,list,i,y);} e.add(f);} check("ViewPager wrapping a list", first(e).rows.size()==14, "rows="+first(e).rows.size());
    // 4 hybrid page: header, list, footer as siblings
    e=new Engine(); for(int k=0;k<=8;k+=2){ f=base("t"); int w=box(f,0,"WebView",0,1200,S); int h=box(f,w,"View",0,200,0); tx(f,h,"عنوان صفحه",200,20,400); tx(f,h,"فروشگاه",200,60,400);
      list=box(f,w,"View",200,1000,0); for(int i=k;i<k+6;i++) card(f,list,i,210+(i-k)*128); int ft=box(f,w,"View",1050,1200,0); tx(f,ft,"نظرسنجی",200,1060,400); tx(f,ft,"مخفی",20,1060,100); e.add(f);}
    check("WebView: header + list + footer siblings", e.sets.size()==1 && first(e).rows.size()==14, "rows="+first(e).rows.size()+" "+first(e).heads);
    // 5 collapsing header
    e=new Engine(); for(int k=0;k<=6;k+=2){ f=base("t"); if(k<4){tx(f,0,"حذف اقلام",200,20,400); tx(f,0,"فروشنده",200,60,400);} else tx(f,0,"جستجو",200,20,400);
      list=box(f,0,"RecyclerView",100,1100,S); for(int i=k;i<k+6;i++) card(f,list,i,110+(i-k)*130); e.add(f);} check("collapsing header does not split the list", e.sets.size()==1, "sheets="+e.sets.size());
    // 6 merge target absent loses data
    e=new Engine(); f=base("t"); list=box(f,0,"RecyclerView",100,1100,S); for(int i=0;i<4;i++) card(f,list,i,110+i*130); e.add(f);
    Profile p=new Profile(); Dataset d=e.sets.get(0); String key=first(e).keys.get(0); p.edit("t",key).into="G:T:999";
    check("broken column merge keeps the data", Export.csv(Export.table(d,p)).contains("6260000000011"), "merged column "+key+" vanished from export");
    // 7 title and subtitle stacked tightly
    f=base("t"); list=box(f,0,"RecyclerView",100,1100,S); for(int i=0;i<4;i++){int y=110+i*130,c=box(f,list,"V",y,y+120,0); tx(f,c,"عنوان "+i,300,y+10,500); tx(f,c,"وضعیت راکد",350,y+32,500); tx(f,c,""+i,20,y+70,60);}
    e=new Engine(); e.add(f); check("separate text nodes stay separate fields", first(e).heads.size()==3, csv(e).split("\n")[1]);
    // 8 colon inside a product name
    f=base("t"); list=box(f,0,"RecyclerView",100,1100,S); for(int i=0;i<5;i++){int y=110+i*130,c=box(f,list,"V",y,y+120,0); tx(f,c,i==2?"ست هدیه: قاشق":"کالا "+i,300,y+10,500); tx(f,c,"626000000001"+i,300,y+40,500);}
    e=new Engine(); e.add(f); check("colon in a name does not create a column", first(e).heads.size()==2, first(e).heads.toString());
    // 9 unit
    e=new Engine(); f=base("t"); list=box(f,0,"RecyclerView",100,1100,S); for(int i=0;i<4;i++) card(f,list,i,110+i*130); e.add(f); check("currency unit survives export", csv(e).contains("ریال"), csv(e).split("\n")[1]);
    // 10 header row inside the list
    f=base("t"); list=box(f,0,"RecyclerView",100,1100,S); String[][] t={{"برند","درصد","فروش"},{"الف","19","1000"},{"ب","13","2000"},{"پ","11","3000"},{"ت","16","4000"}};
    for(int i=0;i<t.length;i++){int y=110+i*80,r=box(f,list,"Row",y,y+70,0); for(int c=0;c<3;c++) tx(f,r,t[i][c],400-c*180,y+20,460-c*180);}
    e=new Engine(); e.add(f); check("table header inside the list names columns", first(e).heads.toString().equals("[برند, درصد, فروش]")&&first(e).rows.size()==4, first(e).heads+" rows="+first(e).rows.size());
    // 11 value that loads late
    e=new Engine(); for(int pass=0;pass<2;pass++){ f=base("t"); list=box(f,0,"RecyclerView",100,1100,S); for(int i=0;i<4;i++){int y=110+i*130,c=box(f,list,"V",y,y+120,0); tx(f,c,"کالا "+i,300,y+10,500); tx(f,c,"626000000001"+i,300,y+40,500); if(pass==1) tx(f,c,(500+i)+" ریال",20,y+80,120);} e.add(f);} 
    check("late-loading price does not duplicate rows", first(e).rows.size()==4, "rows="+first(e).rows.size());
    return fails;
  }
}
