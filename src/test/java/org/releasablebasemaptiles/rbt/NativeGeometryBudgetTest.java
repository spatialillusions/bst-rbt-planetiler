package org.releasablebasemaptiles.rbt;

import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.Test;

class NativeGeometryBudgetTest {
 @Test void residentSerialServicesAreBothReservedEvenWhenTheirCallsDoNotOverlap(){
  long gib=1024L*1024*1024;
  assertEquals(4*gib,RbtMain.nativeGeometryReservation(1,true,true));
  assertEquals(2*gib,RbtMain.nativeGeometryReservation(1,true,false));
  assertEquals(2*gib,RbtMain.nativeGeometryReservation(1,false,true));
  assertEquals(4*gib,RbtMain.nativeGeometryReservation(2,true,true));
  assertEquals(8*gib,RbtMain.nativeGeometryReservation(4,true,true));
  assertEquals(0,RbtMain.nativeGeometryReservation(2,false,false));
  assertThrows(IllegalArgumentException.class,()->RbtMain.nativeGeometryReservation(9,true,true));
 }
}
