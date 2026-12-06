#include "../nativeRuntime/equipment/GripDrawing.h"
#include <cassert>
#include <limits>
using namespace worldGrip;

int main(){
    Matrix human{1,0,0,0, 0,1,0,0, 0,0,1,0, 2,17,-3,1};
    Matrix fox{0,1,0,0, 0,0,.8f,0, .8f,0,0,0, -2,8,-19,1};
    Matrix hidden{0,0,0,0, 0,0,0,0, 0,0,0,0, 5,8,2,1};
    for(bool reverse:{false,true}){
        Choice normal,alternate,both,none;
        for(int i=0;i<2;i++){
            int rank=reverse?1-i:i;
            normal.offer(rank,rank?hidden:human);
            alternate.offer(rank,rank?fox:hidden);
            both.offer(rank,rank?fox:human);
            none.offer(rank,hidden);
        }
        assert(normal.pose==human && alternate.pose==fox && both.pose==human);
        assert(none.rank==0 && none.pose==hidden);
    }
    Choice before;
    Matrix invalid=fox;
    invalid[9]=std::numeric_limits<float>::quiet_NaN();
    before.offer(0,invalid);
    assert(before.rank==-1);
    before.offer(1,fox);
    before.offer(0,hidden);
    assert(before.rank==1);
    HandPoses several;
    several.offer(2,fox);several.offer(0,human);several.offer(2,fox);several.offer(1,hidden);
    assert(several.rank==0 && several.additional.size()==1 && several.additional[0].pose==fox);
    HandPoses single;
    single.offer(0,hidden);single.offer(1,fox);
    assert(single.rank==1 && single.additional.empty());
    Matrix actor={0,1,0,0, -.5,0,0,0, 0,0,1,0, 2,-4,1,1};
    Matrix use={-1,0,0,0, 0,0,.8f,0, 0,.8f,0,0, 1,2,3,1};
    Matrix base=multiply(actor,itemSocket(human,1.f/16)),display{};
    assert(presentation(base,multiply(base,use),display));
    Matrix got=multiply(multiply(actor,itemSocket(fox,1.f/16)),display);
    Matrix expected=multiply(actor,multiply(itemSocket(fox,1.f/16),use));
    for(int j=0;j<16;j++)assert(std::abs(got[j]-expected[j])<1e-5);
    assert(!presentation(hidden,use,display));
    DrawList<int,2> list;
    for(int i=0;i<128;i++)list.append(i*i);
    assert(list.size()==128);
    for(int i=0;i<128;i++)assert(list[i]==i*i);
    HandPoses extras;
    for(int i=5;i>=0;i--)extras.offer(i,human);
    assert(extras.rank==0 && extras.additional.size()==5);
    for(int i=5;i>=0;i--)extras.offer(i,human);
    assert(extras.additional.size()==5);
    static_assert(nameHash("default")==0xdead4915c9c6c0d8ULL && nameHash("rightitem")==0x35397d324d54c8c4ULL);
}
