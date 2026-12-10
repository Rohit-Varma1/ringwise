import { handleCard } from "../../relay/relay.js";

export const onRequest = ({ request, env }) => handleCard(request, env);
