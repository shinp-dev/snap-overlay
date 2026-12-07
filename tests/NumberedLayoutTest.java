import com.shinpstudio.snapoverlay.NumberedLayout;
import java.util.Arrays;

public class NumberedLayoutTest {
    public static void main(String[] args) {
        var pair = new NumberedLayout(new int[]{720,720},new int[]{1440,360});
        assert pair.widths[0] == 688 && pair.widths[1] == 688;
        assert pair.heights[0] == 1376 && pair.heights[1] == 344;
        assert pair.height == 32 + 80 + 1376 + 344;
        int[] w=new int[12],h=new int[12];
        Arrays.fill(w,1080);Arrays.fill(h,2400);
        var full = new NumberedLayout(w,h);
        assert full.height <= NumberedLayout.MAX_HEIGHT && full.widths[0] < 688;
        assert Math.abs(full.heights[0] - full.widths[0] * 2400d /1080) < 3;
        var extreme = new NumberedLayout(new int[]{1,100000},new int[]{100000,1});
        assert extreme.height <= NumberedLayout.MAX_HEIGHT && extreme.heights[1] == 1;
        try {new NumberedLayout(new int[]{0}, new int[]{1}); throw new AssertionError();}
        catch(IllegalArgumentException expected) {}
        System.out.println("Numbered layout tests: OK");
    }
}
