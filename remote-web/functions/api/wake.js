import { handleWake } from "../../relay/relay.js";

export const onRequest = ({ request, env }) => handleWake(request, env);
