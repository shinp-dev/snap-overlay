import com.shinpstudio.snapoverlay.Geometry;
import java.util.*;
public class GeometryTest {
    static void near(double a,double b){if(Math.abs(a-b)>1e-6)throw new AssertionError(a+" != "+b);}
    public static void main(String[] args){
        var p=new ArrayList<Geometry.Pair>();var r=new Random(123);
        for(int i=0;i<40;i++){double x=r.nextDouble()*500,y=r.nextDouble()*400;p.add(new Geometry.Pair(x,y,x*.4+25,y*.4+70));}
        for(int i=0;i<15;i++)p.add(new Geometry.Pair(r.nextDouble()*500,r.nextDouble()*400,r.nextDouble()*500,r.nextDouble()*400));
        var f=Geometry.fit(p,2);if(f==null)throw new AssertionError("fit null");near(f.scale(),.4);near(f.x(),25);near(f.y(),70);
        var a=new Geometry.Tile(0,0,60,100,3);var b=new Geometry.Tile(40,0,60,100,1);
        var c=Geometry.coverage(List.of(a,b),100,100,200,200);near(c.any(),1);near(c.qualified(),.6);
        c=Geometry.coverage(List.of(a,new Geometry.Tile(60,0,40,100,3)),100,100,200,200);near(c.qualified(),1);
        c=Geometry.coverage(List.of(new Geometry.Tile(-5,0,55,100,2),new Geometry.Tile(51,0,55,100,2)),100,100,200,200);near(c.qualified(),.99);
        c=Geometry.coverage(List.of(a,a),100,100,200,200);near(c.qualified(),.6);
        if(Geometry.fit(List.of(),2)!=null)throw new AssertionError("empty fit");
        System.out.println("Geometry tests passed");
    }
}
