import { handleAlert } from "../../relay/relay.js";

export const onRequest = ({ request, env }) => handleAlert(request, env);
