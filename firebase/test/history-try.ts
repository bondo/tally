import firebase from "firebase/compat/app";
import "firebase/compat/auth";
import "firebase/compat/firestore";

export interface Person {
    readonly uid: string;
    readonly db: firebase.firestore.Firestore;
}
export interface Result {
    readonly check: string;
    readonly expected: string;
    readonly got: string;
}

export function target(_args: string[]): { projectId: string; apiKey: string } {
    throw new Error("not written yet");
}

export function tryHistory(_alice: Person, _bob: Person): Promise<Result[]> {
    return Promise.reject(new Error("not written yet"));
}
