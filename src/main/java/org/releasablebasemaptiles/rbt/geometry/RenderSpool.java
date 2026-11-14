package org.releasablebasemaptiles.rbt.geometry;

import java.io.*;
import java.nio.file.*;
import java.util.concurrent.atomic.AtomicLong;

/** One immutable ordered-render result, with globally reserved buffer capacity and a disk fallback. */
final class RenderSpool extends OutputStream {
  private final Path root;
  private final AtomicLong reserved;
  private final long budget;
  private final int perBatch;
  private byte[] memory=new byte[0];
  private int size;
  private Path file;
  private OutputStream disk;
  private boolean closed,released;
  RenderSpool(Path root,AtomicLong reserved,long budget,int perBatch) {
    this.root=root;this.reserved=reserved;this.budget=budget;this.perBatch=perBatch;
  }
  private boolean reserve(int extra) {
    long current;
    do {current=reserved.get();if(extra>budget-current)return false;}
    while(!reserved.compareAndSet(current,current+extra));return true;
  }
  @Override public void write(int value)throws IOException {byte[] one={(byte)value};write(one,0,1);}
  @Override public void write(byte[] value,int offset,int length)throws IOException {
    java.util.Objects.checkFromIndexSize(offset,length,value.length);
    if(closed)throw new IOException("Closed render spool");
    if(disk!=null){disk.write(value,offset,length);return;}
    long needed=(long)size+length;
    if(needed<=perBatch) {
      int capacity=memory.length;
      while(capacity<needed)capacity=(int)Math.min(perBatch,Math.max(8192L,(long)capacity*2));
      int extra=capacity-memory.length;
      if(extra==0||reserve(extra)) {
        if(extra>0){try{memory=java.util.Arrays.copyOf(memory,capacity);}catch(Error error){reserved.addAndGet(-extra);throw error;}}
        System.arraycopy(value,offset,memory,size,length);size+=length;return;
      }
    }
    file=Files.createTempFile(root,"render-",".bin");disk=Files.newOutputStream(file);
    disk.write(memory,0,size);reserved.addAndGet(-memory.length);memory=new byte[0];size=0;
    disk.write(value,offset,length);
  }
  @Override public void close()throws IOException {if(!closed){closed=true;if(disk!=null)disk.close();}}
  InputStream input()throws IOException {
    if(!closed||released)throw new IOException("Render spool is not ready");
    return file==null?new ByteArrayInputStream(memory,0,size):Files.newInputStream(file);
  }
  long length()throws IOException {return file==null?size:Files.size(file);}
  boolean onDisk(){return file!=null;}
  void release()throws IOException {
    if(released)return;
    close();if(file!=null)Files.deleteIfExists(file);
    reserved.addAndGet(-memory.length);memory=new byte[0];size=0;released=true;
  }
}
