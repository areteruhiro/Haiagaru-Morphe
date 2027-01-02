package app.morphe.extension.chmate;

import java.io.IOException;

/** ChMate's native non-timestamp thread namespace. Source IDs remain unchanged upstream. */
final class SiteThreadIds {
    static final long BASE=9240000000L;
    private static final long PART_BASE=100000000000L, PART_END=PART_BASE+90*BASE;
    private static boolean virtual(long number){return number>=PART_BASE&&number<PART_END&&(number-PART_BASE)%BASE>0;}
    static String original(String value)throws IOException{
        long number=Long.parseLong(source(value));
        return Long.toString(virtual(number)?(number-PART_BASE)%BASE:number);
    }
    static int part(String value)throws IOException{
        long number=Long.parseLong(source(value));
        return virtual(number)?(int)((number-PART_BASE)/BASE)+1:0;
    }
    static String continuation(String value,int part)throws IOException{
        String original=original(value);
        if(part==0)return original;
        if(part<0||part>90)throw new IOException("続きの番号が範囲外です");
        return Long.toString(PART_BASE+(part-1)*BASE+Long.parseLong(original));
    }
    static String source(String value)throws IOException{
        if(value==null||!value.matches("[0-9]{1,12}"))throw new IOException("スレ番号が不正です");
        long number=Long.parseLong(value);if(virtual(number))return Long.toString(number);
        if(number>BASE&&number<BASE*2)number-=BASE;
        if(number<=0||number>=BASE)throw new IOException("スレ番号が対応範囲外です");
        return Long.toString(number);
    }
    static long nativeId(String value)throws IOException{
        if(value==null||!value.matches("[0-9]{1,12}"))throw new IOException("スレ番号が不正です");
        long number=Long.parseLong(value);if(virtual(number))return number;
        if(number<=0||number>=BASE)throw new IOException("元サイトのスレ番号が対応範囲外です");
        return BASE+number;
    }
    static long nativeInput(String value)throws IOException{return nativeId(source(value));}
    private SiteThreadIds(){}
}
