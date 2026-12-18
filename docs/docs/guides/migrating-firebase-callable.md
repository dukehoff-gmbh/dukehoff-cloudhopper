---
title: Migrating Firebase Callable Functions
---

# Migrating Firebase Callable Functions

A Firebase callable function (`onCall`) becomes an `@HttpTrigger` function with
`authenticated = true`. This page shows the function, the configuration and what
changes for the client. There are two ways: keep the callable protocol, so that
the client keeps using the Firebase SDK, or switch the client to plain HTTP.

## The callable protocol

A callable is a `POST` with `Content-Type: application/json` and the body
`{"data": <argument>}`; the Firebase SDK adds `Authorization: Bearer <ID token>`
for a signed-in user. A successful call answers 200 with `{"result": <value>}`,
a failed one with `{"error": {"status": "<code>", "message": "<text>"}}` and the
HTTP status of the code (`INVALID_ARGUMENT` 400, `UNAUTHENTICATED` 401,
`PERMISSION_DENIED` 403, `NOT_FOUND` 404, `INTERNAL` 500).

```js
// Firebase Functions
exports.addItem = onCall(async (request) => {
  if (!request.auth) {
    throw new HttpsError("unauthenticated", "sign in first");
  }
  if (!request.data.name) {
    throw new HttpsError("invalid-argument", "name is required");
  }
  const item = await items.add(request.auth.uid, request.data.name);
  return { id: item.id };
});
```

## Authentication

Configure Firebase Authentication as the token provider, with the Firebase
project ID (see [Authentication](writing-functions.md#authentication)):

```hcl
cloudhopper_config = {
  "cloudhopper.auth.issuer"   = "https://securetoken.google.com/my-project"
  "cloudhopper.auth.audience" = "my-project"
}
```

`request.auth.uid` is the claim `sub`, `request.auth.token` the `Claims`.
Unlike `onCall`, the function is not called at all without a valid token: the
generated handler answers 401 first.

## Option 1: keep the protocol

The function takes and returns the envelopes, and reports errors in the
callable format:

```java
public class ItemFunctions {

    public record Call<T>(T data) { }
    public record Result<T>(T result) { }
    public record AddItem(String name) { }
    public record Added(String id) { }

    @Function(name = "addItem")
    @HttpTrigger(method = "POST", path = "/addItem", authenticated = true)
    public HttpResponse<Object> addItem(@RequestBody Call<AddItem> call, @ClaimParam("sub") String uid) {
        if (call.data() == null || call.data().name() == null) {
            return error(400, "INVALID_ARGUMENT", "name is required");
        }
        Item item = items.add(uid, call.data().name());
        return HttpResponse.ok(new Result<>(new Added(item.id())));
    }

    private static HttpResponse<Object> error(int status, String code, String message) {
        return HttpResponse.status(status, Map.of("error", Map.of("status", code, "message", message)));
    }
}
```

The client calls the function at its new address with `httpsCallableFromURL`;
everything else stays the same:

```js
import { getFunctions, httpsCallableFromURL } from "firebase/functions";

const addItem = httpsCallableFromURL(getFunctions(),
    "https://api.example.com/addItem");
const { data } = await addItem({ name: "milk" });   // data.id
```

- Errors the function returns in the callable format arrive as usual, e.g.
  `functions/invalid-argument`. Responses of the handler itself are not in this
  format: a missing or invalid token (401), a body that is not valid JSON for the
  input type (400) and an exception (500) have the body `{"error": "<text>"}`,
  and the SDK reports them as `functions/internal`. Catch exceptions in the
  function and return the callable error if the client distinguishes them.
- The SDK sends `X-Firebase-AppCheck` when App Check is enabled in the app and
  `Firebase-Instance-ID-Token` when Messaging is. Neither is checked; add them to
  the allowed headers of the [CORS policy](../platforms/generator-overview.md#cors)
  if the app sends them.
- Values are plain JSON, except that the protocol encodes a 64-bit `long` as an
  object with `@type` and the value as a string, which the Android and Apple SDKs
  send for `long` values. Use `int` or `double` fields, or a `String`, for values
  that clients send with these SDKs.

## Option 2: plain HTTP

Without the envelopes, the function is an ordinary REST endpoint, and the client
sends the ID token itself:

```java
@Function(name = "addItem")
@HttpTrigger(method = "POST", path = "/items", authenticated = true)
public HttpResponse<Added> addItem(@RequestBody AddItem body, @ClaimParam("sub") String uid) {
    if (body == null || body.name() == null) {
        throw new HttpStatusException(400, "name is required");
    }
    Item item = items.add(uid, body.name());
    return HttpResponse.status(201, new Added(item.id()));
}
```

```js
const token = await getAuth().currentUser.getIdToken();
const response = await fetch("https://api.example.com/items", {
  method: "POST",
  headers: { "Content-Type": "application/json", Authorization: `Bearer ${token}` },
  body: JSON.stringify({ name: "milk" }),
});
if (!response.ok) {
  const { error } = await response.json();   // the message of the exception
  throw new Error(`${response.status}: ${error}`);
}
const { id } = await response.json();
```

`getIdToken()` returns a cached token and refreshes it shortly before it
expires (after an hour).

## What changes for the client

| | `onCall` | Option 1 | Option 2 |
|---|---|---|---|
| Call | `httpsCallable(functions, "addItem")` | `httpsCallableFromURL(functions, url)` | `fetch` with `Authorization: Bearer` |
| Request body | `{"data": …}` | unchanged | the argument itself |
| Response body | `{"result": …}` | unchanged | the value itself |
| Errors | `HttpsError` with a code | returned codes unchanged; the handler's own 400/401/500 as `internal` | HTTP status and `{"error": "<message>"}` |
| CORS | handled by Firebase | a CORS policy of the deployment | a CORS policy of the deployment |
| Numbers | JavaScript numbers (`2`) | Java types: a `double` 2 is `2.0` | Java types: a `double` 2 is `2.0` |

The address of the function depends on the target: the output of
`terraform apply`, or the route of the Spring Boot application, e.g.
`http://localhost:8080/addItem`.
