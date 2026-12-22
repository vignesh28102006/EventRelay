# Optional application deployment

No cluster is created by this project. The Compose stack is the complete local demo. These manifests run the API and two competing workers on an existing private cluster.

1. Build the repository Dockerfile as eventrelay:local and import the image into your local cluster, or set a private registry image in Kustomize.
2. Supply a PostgreSQL database named relay with user relay, a Kafka broker, Redis and a trusted webhook receiver. Adjust relay-settings for their internal addresses. The test receiver resolves as receiver:8000 in the demo. A different origin must be HTTPS and serve /analytics and /email.
3. In the intended namespace create a Secret named relay-secrets with DB_PASSWORD, OPERATOR_PASSWORD and SIGNING_KEY via your secret manager. Keep the namespace isolated. The demo uses shared trust across components.
4. Render with `kubectl kustomize infra/k8s`. Review the target context and namespace before applying with `kubectl apply -k infra/k8s`. Forward the internal service with `kubectl port-forward service/relay-api 18080:8080`.
5. The API stays at one replica for local sessions. Scale the worker Deployment independently. The PostgreSQL leases divide work and Redis limits subscriber traffic across replicas.

Do not expose the actuator endpoints publicly. This template assumes a trusted network. It does not provision TLS, broker replication, a database, a receiver or public ingress.
