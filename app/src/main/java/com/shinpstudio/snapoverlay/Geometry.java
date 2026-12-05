package com.shinpstudio.snapoverlay;

import java.util.*;

/** Android-independent scale/translation fit and exact rectangular coverage. */
public final class Geometry {
    private Geometry() {}
    public record Pair(double sx, double sy, double rx, double ry) {}
    public record Fit(double scale, double x, double y, int inliers, double rms) {}
    public record Tile(double x, double y, double w, double h, double density) {}
    public record Coverage(double any, double qualified) {}
    public static Fit fit(List<Pair> p, double tolerance) {
        if (p.size()<8) return null;
        Random random = new Random(41); Fit best=null;
        for(int k=0;k<1600;k++) {
            Pair a=p.get(random.nextInt(p.size())), b=p.get(random.nextInt(p.size()));
            double dx=b.sx-a.sx,dy=b.sy-a.sy, len=dx*dx+dy*dy;
            if(len<100) continue;
            double s=(dx*(b.rx-a.rx)+dy*(b.ry-a.ry))/len;
            if(s<0.025 || s>1.25) continue;
            Fit f=score(p,s,a.rx-s*a.sx,a.ry-s*a.sy,tolerance);
            if(best==null || f.inliers>best.inliers || (f.inliers==best.inliers && f.rms<best.rms)) best=f;
        }
        if(best==null || best.inliers<8 || best.inliers< p.size()*0.22) return null;
        List<Pair> in=new ArrayList<>();
        for(Pair a:p) if(Math.hypot(best.scale*a.sx+best.x-a.rx,best.scale*a.sy+best.y-a.ry)<=tolerance) in.add(a);
        double sx=0,sy=0,rx=0,ry=0;
        for(Pair a:in){sx+=a.sx;sy+=a.sy;rx+=a.rx;ry+=a.ry;}
        sx/=in.size();sy/=in.size();rx/=in.size();ry/=in.size();
        double num=0,den=0,minX=Double.MAX_VALUE,maxX=-Double.MAX_VALUE,minY=Double.MAX_VALUE,maxY=-Double.MAX_VALUE;
        for(Pair a:in){num+=(a.sx-sx)*(a.rx-rx)+(a.sy-sy)*(a.ry-ry);den+=(a.sx-sx)*(a.sx-sx)+(a.sy-sy)*(a.sy-sy);minX=Math.min(minX,a.sx);maxX=Math.max(maxX,a.sx);minY=Math.min(minY,a.sy);maxY=Math.max(maxY,a.sy);}
        if(den<100 || maxX-minX<20 || maxY-minY<20) return null;
        double s=num/den;
        if(s<0.025 || s>1.25) return null;
        Fit f=score(p,s,rx-s*sx,ry-s*sy,tolerance);
        return f.inliers>=8 && f.inliers>=p.size()*0.22 ? f:null;
    }
    private static Fit score(List<Pair> p,double s,double x,double y,double tol){
        int n=0; double e=0;
        for(Pair a:p){double d=Math.hypot(a.sx*s+x-a.rx,a.sy*s+y-a.ry);if(d<=tol){n++;e+=d*d;}}
        return new Fit(s,x,y,n,n==0?Double.MAX_VALUE:Math.sqrt(e/n));
    }
    /** Continuous union, used for display. Export uses conservative integer pixel rectangles. */
    public static Coverage coverage(List<Tile> tiles,int refW,int refH,int outW,int outH){
        double target=Math.max((double)outW/refW,(double)outH/refH);
        List<Tile> any=new ArrayList<>(),good=new ArrayList<>();
        for(Tile t:tiles){
            // Round only to pixel centers, same convention as the rendered bitmap.
            double x=Math.max(0,Math.ceil(t.x*outW/refW-0.5));
            double y=Math.max(0,Math.ceil(t.y*outH/refH-0.5));
            double r=Math.min(outW,Math.ceil((t.x+t.w)*outW/refW-0.5));
            double b=Math.min(outH,Math.ceil((t.y+t.h)*outH/refH-0.5));
            if(r<=x||b<=y) continue;
            Tile p=new Tile(x,y,r-x,b-y,t.density);any.add(p);
            if(t.density>=target-1e-6) good.add(p);
        }
        double total=(double)outW*outH;
        return new Coverage(union(any)/total,union(good)/total);
    }
    private static double union(List<Tile> a){
        TreeSet<Double> xs=new TreeSet<>();for(Tile t:a){xs.add(t.x);xs.add(t.x+t.w);}
        if(xs.size()<2)return 0;List<Double> x=new ArrayList<>(xs);double area=0;
        for(int i=0;i<x.size()-1;i++){
            double left=x.get(i),right=x.get(i+1);List<double[]> intervals=new ArrayList<>();
            for(Tile t:a)if(t.x<=left&&t.x+t.w>=right) intervals.add(new double[]{t.y,t.y+t.h});
            intervals.sort(Comparator.comparingDouble(v->v[0]));double end=0,length=0;boolean first=true;
            for(double[] v:intervals){if(first||v[0]>end){length+=v[1]-v[0];end=v[1];first=false;}else if(v[1]>end){length+=v[1]-end;end=v[1];}}
            area+=(right-left)*length;
        }return area;
    }
}
