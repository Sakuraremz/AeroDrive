package com.sakura.aerodrive.client;

import com.mojang.blaze3d.vertex.BufferBuilder;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/** Small, solid VX-07 silhouette in pack coordinates. No player, skin, world or OBJ lookups. */
final class DistantPack {
    private static final int TOP = 0x929fa9, SIDE = 0x424e59, DARK = 0x202b36;
    static long frame;

    static float scale(double distance) {
        // At long range the actual wingspan is sub-pixel. Keep a small angular silhouette.
        return 1 + Math.clamp(((float) distance - 160f) / 88f, 0, 9);
    }

    static void draw(BufferBuilder out, FlightView v, Vec3 pos, Vec3 camera, float pt, float size) {
        Matrix4f body = new Matrix4f().translation((float)(pos.x-camera.x), (float)(pos.y-camera.y)+.9f,
                (float)(pos.z-camera.z)).scale(size).translate(0,-.9f,0).mul(FlightRender.modelToWorld(v,pt));
        Vector3f tmp = new Vector3f();
        box(out, body, tmp, -.21f,-.08f,.12f, .21f,.75f,.42f, TOP, SIDE);
        box(out, body, tmp, -.125f,.13f,.421f, .125f,.38f,.44f, v.color(), DARK);
        float fold = 1 - Mth.clamp(v.blend(pt) * 1.4f, 0f, 1f);
        for (int s = -1; s <= 1; s += 2) {
            float pod = s * PropulsionPackLayer.NOZZLE_X;
            box(out,body,tmp,pod-.14f,.015f,.17f,pod+.14f,.86f,.46f,0x76828d,DARK);
            box(out,body,tmp,pod-.09f,.86f,.23f,pod+.09f,.89f,.40f,0xff9b55,0xffac64);
            // Canted tail fins.
            vertex(out,body,tmp,s*.13f,.54f,.38f,SIDE);
            vertex(out,body,tmp,s*.33f,.74f,.61f,TOP);
            vertex(out,body,tmp,s*.37f,.91f,.58f,SIDE);
            vertex(out,body,tmp,s*.16f,.85f,.36f,DARK);
            if (fold > .01f) box(out,body,tmp,s*.34f,.22f,.21f,s*(.36f+.29f*fold),.46f,.31f+.15f*fold,SIDE,DARK);
            Matrix4f wing = PropulsionPackLayer.wingMatrix(new Matrix4f(body),s,fold);
            // Swept, tapered foil and a raised tip. Both sides are visible in this batch.
            vertex(out,wing,tmp,s*.32f,0,.25f,TOP);
            vertex(out,wing,tmp,s*1.55f,.58f,.25f,TOP);
            vertex(out,wing,tmp,s*1.45f,.84f,.25f,SIDE);
            vertex(out,wing,tmp,s*.32f,.58f,.25f,SIDE);
            vertex(out,wing,tmp,s*.32f,0,.25f,TOP);
            vertex(out,wing,tmp,s*.32f,.1f,.17f,DARK);
            vertex(out,wing,tmp,s*1.55f,.66f,.19f,DARK);
            vertex(out,wing,tmp,s*1.55f,.58f,.25f,SIDE);
            vertex(out,wing,tmp,s*.32f,.1f,.17f,DARK);
            vertex(out,wing,tmp,s*.32f,.58f,.25f,SIDE);
            vertex(out,wing,tmp,s*1.45f,.84f,.25f,SIDE);
            vertex(out,wing,tmp,s*1.55f,.66f,.19f,DARK);
            vertex(out,wing,tmp,s*1.43f,.60f,.25f,SIDE);
            vertex(out,wing,tmp,s*1.56f,.74f,.41f,TOP);
            vertex(out,wing,tmp,s*1.56f,.91f,.40f,v.color());
            vertex(out,wing,tmp,s*1.43f,.84f,.25f,DARK);
        }
    }

    // Indices use x,y,z bits 0,1,2. The two end faces stay visible at head-on angles.
    private static final int[] FACES = {4,5,7,6, 0,2,3,1, 0,4,6,2, 1,3,7,5, 0,1,5,4, 2,6,7,3};
    private static void box(BufferBuilder out, Matrix4f mat, Vector3f tmp,
                            float x0,float y0,float z0,float x1,float y1,float z1,int top,int side) {
        for (int i=0; i<FACES.length; i++) {
            int n = FACES[i];
            vertex(out,mat,tmp,(n&1)==0?x0:x1,(n&2)==0?y0:y1,(n&4)==0?z0:z1,i<4?top:side);
        }
    }

    private static void vertex(BufferBuilder out, Matrix4f mat, Vector3f tmp,float x,float y,float z,int rgb) {
        mat.transformPosition(x,y,z,tmp);
        out.addVertex(tmp.x,tmp.y,tmp.z).setUv(.5f,.5f).setColor(0xff000000 | rgb);
    }
    private DistantPack() {}
}
