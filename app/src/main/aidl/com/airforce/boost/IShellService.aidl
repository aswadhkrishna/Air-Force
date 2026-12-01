package com.airforce.boost;

import android.os.Bundle;

interface IShellService {
    void destroy() = 16777114;
    Bundle exec(String command) = 1;
}
