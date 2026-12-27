package com.rudra.retro;

/** Two exclusive controller leases. Full snapshots make lost releases recoverable. No Android dependency. */
final class RetroPadState {
    private final String[] owners=new String[2];
    private final boolean[] wireless=new boolean[2];
    private final int[] masks=new int[2];
    private final long[] sequences={-1,-1},seen=new long[2];
    private static final int MAX_EDGES = 8;
    private static final long MAX_EDGE_AGE_MS = 160;
    private final int[][] edges = new int[2][MAX_EDGES];
    private final long[][] edgeTimes = new long[2][MAX_EDGES];
    private final int[] head = new int[2], size = new int[2];
    static final long RELEASE_MS=1800, LEASE_MS=6000;
    synchronized int claim(String owner,boolean phone,long now){
        return claimPreferred(owner,phone,now,0);
    }
    synchronized int claimPreferred(String owner,boolean phone,long now,int preferredSlot){
        expire(now);
        if(owner==null)return 0;
        for(int i=0;i<2;i++)if(owner.equals(owners[i])){seen[i]=now;masks[i]=0;size[i]=0;return i+1;}
        if(preferredSlot==1||preferredSlot==2){
            int idx=preferredSlot-1;
            if(owners[idx]==null){owners[idx]=owner;wireless[idx]=phone;sequences[idx]=-1;seen[idx]=now;masks[idx]=0;size[idx]=0;return preferredSlot;}
            if(preferredSlot==2)return 0;
        }
        for(int i=0;i<2;i++)if(owners[i]==null){owners[i]=owner;wireless[i]=phone;sequences[i]=-1;seen[i]=now;masks[i]=0;size[i]=0;return i+1;}
        return 0;
    }
    synchronized boolean update(String owner,long seq,int mask,long now){
        return update(owner,seq,mask,now,false,false);
    }
    synchronized boolean update(String owner,long seq,int mask,long now,boolean queueEdges,boolean reset){
        return update(owner,seq,mask,now,queueEdges,reset,false);
    }
    synchronized boolean update(String owner,long seq,int mask,long now,boolean queueEdges,boolean reset,boolean extendedButtons){
        if(owner==null||seq<0||mask<0||mask>0x3fff)return false;
        expire(now);
        for(int i=0;i<2;i++)if(owner.equals(owners[i])){
            if(seq<=sequences[i]||(wireless[i]&&!extendedButtons&&mask>255))return false;
            sequences[i]=seq;
            seen[i]=now;
            if (reset || !queueEdges) size[i]=0;
            if (queueEdges && !reset && masks[i]!=mask) {
                if (size[i]==MAX_EDGES) {
                    head[i]=(head[i]+1)%MAX_EDGES;
                    size[i]--;
                }
                int tail=(head[i]+size[i])%MAX_EDGES;
                edges[i][tail]=mask;
                edgeTimes[i][tail]=now;
                size[i]++;
            }
            masks[i]=mask;
            return true;
        }
        return false;
    }
    synchronized void release(String owner){if(owner==null)return;for(int i=0;i<2;i++)if(owner.equals(owners[i])){owners[i]=null;masks[i]=0;size[i]=0;sequences[i]=-1;}}
    synchronized void touch(String owner,long now){if(owner==null)return;for(int i=0;i<2;i++)if(owner.equals(owners[i])){seen[i]=now;return;}}
    synchronized void clearButtons(){masks[0]=masks[1]=0;size[0]=size[1]=0;}
    synchronized void clear(){owners[0]=owners[1]=null;clearButtons();}
    synchronized void expire(long now){expireState(now);}
    /** Returns flags: bit 0 = any mask cleared, bit 1 = slot 1 released/cleared, bit 2 = slot 2 released/cleared. */
    synchronized int expireState(long now){
        int flags=0;
        for(int i=0;i<2;i++)if(owners[i]!=null&&wireless[i]){
            if(now-seen[i]>=RELEASE_MS){
                if(masks[i]!=0||size[i]!=0){flags|=1;flags|=(i==0?2:4);}
                masks[i]=0;size[i]=0;
            }
            if(now-seen[i]>=LEASE_MS){
                owners[i]=null;
                flags|=1;
                flags|=(i==0?2:4);
            }
        }
        return flags;
    }
    synchronized int mask(int player,long now){
        if(player<1||player>2)return 0;
        expire(now);
        int slot=player-1;
        while(size[slot]>0){
            int index=head[slot];
            head[slot]=(index+1)%MAX_EDGES;
            size[slot]--;
            if(now-edgeTimes[slot][index]<=MAX_EDGE_AGE_MS)return edges[slot][index];
        }
        return masks[slot];
    }
    synchronized int slot(String owner){if(owner==null)return 0;for(int i=0;i<2;i++)if(owner.equals(owners[i]))return i+1;return 0;}
    synchronized int slot(String owner,long now){expire(now);return slot(owner);}
    synchronized long sequence(String owner,long now){expire(now);if(owner==null)return -1;for(int i=0;i<2;i++)if(owner.equals(owners[i]))return sequences[i];return -1;}
    synchronized int occupiedSlots(long now) {
        expire(now);
        return (owners[0] == null ? 0 : 1) | (owners[1] == null ? 0 : 2);
    }
    synchronized int count(long now){return Integer.bitCount(occupiedSlots(now));}
}
