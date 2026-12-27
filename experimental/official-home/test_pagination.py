#!/usr/bin/env python3
"""Compile and exercise the actual patched Home paginator with synthetic API responses."""
from pathlib import Path
import subprocess
import tempfile

root = Path(__file__).resolve().parents[2]
source = root / "MediaServiceCore/youtubeapi/src/main/java/com/liskovsoft/youtubeapi/service/YouTubeContentService.java"
text = source.read_text()
method = text.split("    private void emitHomeGroups(", 1)[1].split("    private void emitGroups(", 1)[0]
method = "    private void emitHomeGroups(" + method
java = r'''
import java.util.*;
public class HomeFeedTest {
    static class kotlin {
        static class Pair<A,B> {
            A a; B b;
            Pair(A a,B b) { this.a=a; this.b=b; }
            A getFirst(){return a;}
            B getSecond(){return b;}
        }
    }
    static class MediaItem {
        String id;
        MediaItem(String id){this.id=id;}
        String getVideoId(){return id;}
        String getTitle(){return id;}
        String getPlaylistId(){return null;}
        String getChannelId(){return null;}
    }
    static class MediaGroup {
        static final int TYPE_HOME=0;
        List<MediaItem> items;
        MediaGroup(String id){items=List.of(new MediaItem(id));}
        String getTitle(){return "Recommended";}
        List<MediaItem> getMediaItems(){return items;}
    }
    static class ObservableEmitter<T> {
        boolean disposed, done, cancelOnEmit;
        List<T> received=new ArrayList<>();
        boolean isDisposed(){return disposed;}
        void onComplete(){done=true;}
    }
    Map<String,kotlin.Pair<List<MediaGroup>,String>> pages=new HashMap<>();
    int requests;
    HomeFeedTest getBrowseService2(){return this;}
    kotlin.Pair<List<MediaGroup>,String> continueSectionList(String key,int type){
        if(type!=MediaGroup.TYPE_HOME)throw new AssertionError("Wrong section");
        requests++; return pages.get(key);
    }
    void emitGroupsPartial(ObservableEmitter<List<MediaGroup>> e,List<MediaGroup> groups){
        e.received.add(groups); if(e.cancelOnEmit)e.disposed=true;
    }
    static kotlin.Pair<List<MediaGroup>,String> page(String video,String key){
        return new kotlin.Pair<>(List.of(new MediaGroup(video)),key);
    }
    static void check(boolean v){if(!v)throw new AssertionError();}
    void run(){
        ObservableEmitter<List<MediaGroup>> e=new ObservableEmitter<>();
        pages.put("a",page("B","b")); pages.put("b",page("A","c"));
        emitHomeGroups(e,page("A","a"));
        check(e.received.size()==2&&requests==2&&e.done);
        check(e.received.get(1).get(0).items.get(0).id.equals("B"));
        // Same title but changed item IDs: do not discard valid pages.
        requests=0; pages.clear(); e=new ObservableEmitter<>();
        pages.put("a",page("B","a")); emitHomeGroups(e,page("A","a"));
        check(e.received.size()==2&&requests==1&&e.done);
        // Cancellation stops requests immediately.
        requests=0; e=new ObservableEmitter<>(); e.cancelOnEmit=true;
        emitHomeGroups(e,page("A","a")); check(requests==0&&!e.done);
        // Null pages complete cleanly.
        requests=0; e=new ObservableEmitter<>(); emitHomeGroups(e,null);
        check(e.received.isEmpty()&&e.done&&requests==0);
        // Endless changing feed has a hard bound.
        requests=0; pages.clear(); e=new ObservableEmitter<>();
        for(int i=0;i<60;i++) pages.put("k"+i,page("V"+i,"k"+(i+1)));
        emitHomeGroups(e,page("start","k0"));
        check(e.received.size()==50&&requests==49&&e.done);
        System.out.println("Home pagination: five tests passed");
    }
    public static void main(String[] args){new HomeFeedTest().run();}
''' + method + "\n}\n"
with tempfile.TemporaryDirectory() as d:
    path=Path(d)/"HomeFeedTest.java"
    path.write_text(java)
    subprocess.run(["javac",str(path)],check=True)
    subprocess.run(["java","-cp",d,"HomeFeedTest"],check=True)
