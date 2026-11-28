package com.example.api.infrastructure.adapter.in.rest.controller;

import com.example.api.application.port.in.*;
import com.example.api.domain.entity.*;
import com.example.api.infrastructure.adapter.in.rest.dto.*;
import com.example.api.infrastructure.security.CurrentFirebaseSession;
import jakarta.inject.Inject;
import jakarta.validation.Valid;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.*;
import io.smallrye.common.annotation.Blocking;
import org.eclipse.microprofile.openapi.annotations.Operation;
import org.eclipse.microprofile.openapi.annotations.security.SecurityRequirement;

@Path("/api/v1") @Produces(MediaType.APPLICATION_JSON) @Blocking
@SecurityRequirement(name="FirebaseBearer")
@org.eclipse.microprofile.openapi.annotations.security.SecurityScheme(securitySchemeName="FirebaseBearer",
    type=org.eclipse.microprofile.openapi.annotations.enums.SecuritySchemeType.HTTP,scheme="bearer",bearerFormat="Firebase ID token")
public class IdentityController {
    @Inject CurrentFirebaseSession current;
    @Inject ReadSession readSession;
    @Inject CompleteProfile complete;
    @Inject GetMyProfile myProfile;
    @Inject Logout logout;
    @Inject ManageAccount account;
    public record SessionResponse(String uid,String email,String displayName,String photoUrl,String provider,
                                  String status,boolean profileComplete,String nextAction) {}
    @GET @Path("/session") @Operation(summary="Consulta la sesión; sin perfil persistido devuelve PENDING de forma reintentable")
    public SessionResponse session() {
        var identity = current.get(); var profile = readSession.execute(identity);
        return new SessionResponse(identity.uid(),identity.email(),identity.displayName(),identity.photoUrl(),identity.provider(),
            profile.status().name(),profile.complete(),profile.complete()?"ENTER":"COMPLETE_PROFILE");
    }
    @POST @Path("/me/complete") @Consumes(MediaType.APPLICATION_JSON)
    @Operation(summary="Completa perfil y reserva username de forma atómica; reintento idéntico idempotente")
    public ProfileResponse complete(@Valid CompleteProfileRequest request) {
        return ProfileResponse.from(complete.execute(current.get(),
            new ProfileDraft(request.firstName(),request.lastName(),request.username(),request.avatar())));
    }
    @GET @Path("/me") @Operation(summary="Perfil propio; requiere perfil completo")
    public ProfileResponse me() { return ProfileResponse.from(myProfile.execute(current.get())); }
    @PATCH @Path("/me") @Consumes(MediaType.APPLICATION_JSON)
    @Operation(summary="Edita perfil propio y cambia la reserva de username atómicamente")
    public ProfileResponse update(@Valid CompleteProfileRequest request) {
        return ProfileResponse.from(account.update(current.get(), new ProfileDraft(
            request.firstName(), request.lastName(), request.username(), request.avatar())));
    }
    public record EmailRequest(@jakarta.validation.constraints.NotBlank @jakarta.validation.constraints.Email
                               @jakarta.validation.constraints.Size(max=254) String email) {}
    @POST @Path("/me/email/check") @Consumes(MediaType.APPLICATION_JSON)
    @Operation(summary="Comprueba política y colisión del correo; no cambia Firebase Auth")
    public Response checkEmail(@Valid EmailRequest request) {
        account.checkEmail(current.get(), request.email());
        return Response.noContent().header("Cache-Control", "no-store").build();
    }
    @POST @Path("/me/email/sync")
    @Operation(summary="Sincroniza el correo canónico de Firebase Auth tras verificar el cambio")
    public ProfileResponse syncEmail() { return ProfileResponse.from(account.synchronizeEmail(current.get())); }
    @DELETE @Path("/me")
    @Operation(summary="Acepta baja irreversible; bloquea acceso y encola limpieza recuperable de datos y Auth")
    public Response delete() {
        account.delete(current.get());
        return Response.accepted(java.util.Map.of("status", "DELETION_PENDING"))
            .header("Cache-Control", "no-store").build();
    }
    @POST @Path("/session/logout") @Operation(summary="Invalida el ID token actual; el cliente también debe ejecutar Firebase signOut")
    @org.eclipse.microprofile.openapi.annotations.responses.APIResponse(responseCode="204",description="ID token actual invalidado")
    public Response logout() { logout.execute(current.get()); return Response.noContent().header("Cache-Control","no-store").build(); }
}
