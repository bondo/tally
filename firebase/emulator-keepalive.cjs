// M2-190 (#1209): a preload for the process that runs the emulators (NODE_OPTIONS="--require=<this file>"). Node closes
// an idle HTTP connection about 6 s after its answer (it announces 5 s and adds 1), while Android's HttpURLConnection
// keeps it for 5 minutes. A POST sent as the Auth emulator closes it gets "unexpected end of stream", and the Auth SDK
// cannot send it again. With a longer time here the phone always drops the connection first.
const http = require("node:http");

const IDLE_MS = 600_000;
const listen = http.Server.prototype.listen;

http.Server.prototype.listen = function (...args) {
    this.keepAliveTimeout = IDLE_MS;
    return listen.apply(this, args);
};
