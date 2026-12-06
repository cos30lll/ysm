#include "../nativeRuntime/actors/FireworkWorld.h"
#include <cassert>

int main(){
    using namespace firework;
    Launches shots;
    int server,client,dimension,other;
    World local{&server,&client,&dimension,37};
    auto time=Clock::now();
    shots.observe(local,time);
    assert(!shots.capture(&server,42) && !shots.capture(&other,37) && !shots.capture(nullptr,37));
    auto ticket=shots.capture(&server,37);
    assert(ticket);
    shots.registered(ticket,108,time);
    assert(shots.local(&client,&dimension,108,time));
    assert(!shots.local(&server,&dimension,108,time) && !shots.local(&client,&other,108,time));
    assert(!shots.local(&client,&dimension,109,time));
    auto later=time+std::chrono::seconds(6);
    shots.observe(local,later);
    assert(!shots.local(&client,&dimension,108,later));
    local.dimension=&other;
    shots.observe(local,later);
    shots.registered(ticket,109,later);
    assert(!shots.local(&client,&other,109,later));
    ticket=shots.capture(&server,37);
    shots.reset();
    shots.observe(local,later);
    shots.registered(ticket,109,later);
    assert(!shots.local(&client,&other,109,later));
}
